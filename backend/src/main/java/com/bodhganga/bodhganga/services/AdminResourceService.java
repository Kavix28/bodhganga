package com.bodhganga.bodhganga.services;

import com.bodhganga.bodhganga.controllers.StateController;
import com.bodhganga.bodhganga.entity.IngestionStatus;
import com.bodhganga.bodhganga.entity.Product;
import com.bodhganga.bodhganga.entity.State;
import com.bodhganga.bodhganga.repo.ProductRepo;
import com.bodhganga.bodhganga.repo.StateRepo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Date;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
public class AdminResourceService {

    private static final Logger log = LoggerFactory.getLogger(AdminResourceService.class);
    private static final long MAX_FILE_SIZE_BYTES = 50 * 1024 * 1024L; // 50 MB
    private static final java.util.Set<String> ALLOWED_EXTENSIONS = java.util.Set.of(
            "pdf", "doc", "docx", "png", "jpg", "jpeg", "webp", "mp3", "wav", "m4a", "aac", "ogg", "mp4");

    private final ProductRepo productRepo;
    private final StateRepo stateRepo;
    private final S3Service s3Service;

    public AdminResourceService(ProductRepo productRepo, StateRepo stateRepo, S3Service s3Service) {
        this.productRepo = productRepo;
        this.stateRepo = stateRepo;
        this.s3Service = s3Service;
    }

    public ResourceUploadResult uploadResource(
            MultipartFile file,
            String stateSlugInput,
            String districtSlugInput,
            boolean isFree,
            String categoryInput,
            String titleInput,
            String descriptionInput,
            boolean publish) throws IOException {
        return uploadResource(file, stateSlugInput, districtSlugInput, null, isFree, categoryInput, titleInput, descriptionInput, publish);
    }

    public ResourceUploadResult uploadResource(
            MultipartFile file,
            String stateSlugInput,
            String districtSlugInput,
            String resourceScopeInput,
            boolean isFree,
            String categoryInput,
            String titleInput,
            String descriptionInput,
            boolean publish) throws IOException {
        return uploadResource(file, stateSlugInput, districtSlugInput, resourceScopeInput, isFree,
                categoryInput, titleInput, descriptionInput, publish, null);
    }

    public ResourceUploadResult uploadResource(
            MultipartFile file,
            String stateSlugInput,
            String districtSlugInput,
            String resourceScopeInput,
            boolean isFree,
            String categoryInput,
            String titleInput,
            String descriptionInput,
            boolean publish,
            Double requestedPrice) throws IOException {

        // 1. Validate inputs
        String effectiveTitle = titleInput != null ? titleInput.trim() : "";
        if (effectiveTitle.isBlank()) {
            String orig = file != null ? file.getOriginalFilename() : null;
            if (orig != null && !orig.isBlank()) {
                effectiveTitle = Product.stripExtension(orig.trim());
            }
        }
        if (effectiveTitle.isBlank()) {
            throw new IllegalArgumentException("Title is required.");
        }

        // 2. State Validation
        String cleanStateSlug = Product.generateSlug(stateSlugInput);
        State canonicalState = findCanonicalState(cleanStateSlug);
        if (canonicalState == null) {
            throw new IllegalArgumentException("INVALID_STATE: State does not exist for slug '" + stateSlugInput + "'");
        }

        // 3. Scope & District Validation
        String cleanDistrictSlug = Product.generateSlug(districtSlugInput);
        boolean isStateScope;
        if (resourceScopeInput != null && !resourceScopeInput.isBlank()) {
            String trimmedScope = resourceScopeInput.trim().toUpperCase();
            if ("STATE".equals(trimmedScope)) {
                isStateScope = true;
                cleanDistrictSlug = "general";
            } else if ("DISTRICT".equals(trimmedScope)) {
                if (cleanDistrictSlug == null || cleanDistrictSlug.isBlank() || "general".equalsIgnoreCase(cleanDistrictSlug) || "state".equalsIgnoreCase(cleanDistrictSlug)) {
                    throw new IllegalArgumentException("INVALID_DISTRICT_SCOPE: District content requires a valid district slug, not 'general'.");
                }
                isStateScope = false;
            } else {
                throw new IllegalArgumentException("INVALID_RESOURCE_SCOPE: Resource scope must be either 'STATE' or 'DISTRICT'. Received: '" + resourceScopeInput + "'");
            }
        } else {
            isStateScope = cleanDistrictSlug == null || cleanDistrictSlug.isBlank() || "general".equalsIgnoreCase(cleanDistrictSlug) || "state".equalsIgnoreCase(cleanDistrictSlug);
            if (isStateScope) {
                cleanDistrictSlug = "general";
            }
        }

        String canonicalDistrictName;
        if (isStateScope) {
            cleanDistrictSlug = "general";
            canonicalDistrictName = "general";
        } else {
            canonicalDistrictName = findCanonicalDistrict(canonicalState, cleanDistrictSlug);
            if (canonicalDistrictName == null) {
                throw new IllegalArgumentException("INVALID_DISTRICT: District '" + districtSlugInput
                        + "' does not belong to state '" + canonicalState.getName() + "'");
            }
        }

        // 3.5 Validation of Category based on Scope
        String rawCat = categoryInput != null ? categoryInput.trim() : "";
        String finalCategory;
        String finalCategorySlug;
        String finalSectionSlug;

        if (isStateScope) {
            String lowerCat = rawCat.toLowerCase();
            if (lowerCat.equals("free") || lowerCat.equals("paid") || lowerCat.contains("free") || lowerCat.contains("paid")) {
                throw new IllegalArgumentException("INVALID_STATE_CATEGORY: State-level resources cannot be catalogued as Free or Paid. Allowed categories ONLY: Art & Culture, History, Heritage & Sites, Geography.");
            }
            String canonical = Product.resolveCanonicalCategory(rawCat);
            if (canonical == null) {
                throw new IllegalArgumentException("INVALID_STATE_CATEGORY: State-level resources must belong ONLY to 'Art & Culture', 'History', 'Heritage & Sites', or 'Geography'. Received: '" + categoryInput + "'");
            }
            finalCategory = canonical;
            finalCategorySlug = Product.resolveCanonicalCategorySlug(rawCat);
            finalSectionSlug = finalCategorySlug;
            isFree = true;
        } else {
            // District Scope: Only Free or Paid allowed
            String lowerCat = rawCat.toLowerCase();
            if (lowerCat.contains("history") || lowerCat.contains("heritage") || lowerCat.contains("geography") || lowerCat.contains("art") || lowerCat.contains("culture") || lowerCat.contains("monument") || lowerCat.contains("site")) {
                throw new IllegalArgumentException("INVALID_DISTRICT_CATEGORY: District-level resources cannot use state categories ('" + categoryInput + "'). Content at district level must belong ONLY to 'Free' or 'Paid' sections.");
            }
            if (lowerCat.equals("free")) {
                finalCategory = "Free";
                finalCategorySlug = "free";
                finalSectionSlug = "free";
                isFree = true;
            } else if (lowerCat.equals("paid")) {
                finalCategory = "Paid";
                finalCategorySlug = "paid";
                finalSectionSlug = "paid";
                isFree = false;
            } else if (isFree) {
                finalCategory = "Free";
                finalCategorySlug = "free";
                finalSectionSlug = "free";
            } else {
                finalCategory = "Paid";
                finalCategorySlug = "paid";
                finalSectionSlug = "paid";
            }
        }

        // 4. Multi-format File & MIME Validation
        validateFile(file);

        byte[] fileBytes = file.getBytes();
        String originalFilename = file.getOriginalFilename();
        if (originalFilename == null || originalFilename.isBlank()) {
            originalFilename = titleInput.trim();
        }

        String ext = Product.getFileExtension(originalFilename);
        if (ext.isBlank()) {
            ext = "pdf";
        }

        String mimeType = file.getContentType();
        if (mimeType == null || mimeType.isBlank() || "application/octet-stream".equalsIgnoreCase(mimeType)) {
            mimeType = Product.determineMimeType(originalFilename);
        }

        String contentType = Product.determineContentType(mimeType, originalFilename);

        // 5. Calculate SHA-256 Content Hash
        String contentHash = calculateSha256(fileBytes);

        // 6. Free / Paid Semantics
        double price = isFree ? 0.0 : (requestedPrice != null && requestedPrice > 0.0 ? requestedPrice : 99.0);

        // 7. Destination-Aware Duplicate Identity Check & Metadata Healing
        // Logical Resource Identity:
        // STATE: contentHash + stateSlug + resourceScope(STATE) + districtSlug(general) + categorySlug
        // DISTRICT: contentHash + stateSlug + resourceScope(DISTRICT) + districtSlug + accessTier(isFree)
        String finalContentArea = isStateScope ? "STATE_CONTENT" : (isFree ? "FREE_DISTRICT_CONTENT" : "PAID_DISTRICT_RESOURCES");
        String finalResourceScope = isStateScope ? Product.SCOPE_STATE : Product.SCOPE_DISTRICT;

        Map<String, Product> hashMatchesById = new LinkedHashMap<>();
        List<Product> byContentHash = productRepo.findAllByContentHash(contentHash);
        if (byContentHash != null) {
            for (Product p : byContentHash) {
                if (p != null) {
                    hashMatchesById.put(p.getId() != null ? p.getId() : ("obj-" + System.identityHashCode(p)), p);
                }
            }
        }
        List<Product> byChecksumList = productRepo.findAllByChecksum(contentHash);
        if (byChecksumList != null) {
            for (Product p : byChecksumList) {
                if (p != null) {
                    hashMatchesById.putIfAbsent(p.getId() != null ? p.getId() : ("obj-" + System.identityHashCode(p)), p);
                }
            }
        }
        List<Product> hashMatches = new ArrayList<>(hashMatchesById.values());

        // Filter hash matches belonging to the current target state
        List<Product> stateMatches = hashMatches.stream()
                .filter(p -> p != null && cleanStateSlug.equalsIgnoreCase(resolveEffectiveStateSlug(p)))
                .collect(Collectors.toList());

        // Step A: Check for EXACT DUPLICATE (Active document matching this exact logical destination & tier)
        Product exactDuplicate = null;
        for (Product candidate : stateMatches) {
            if ((isStateScope || matchesLogicalTier(candidate, isFree))
                    && isExactDestinationMatch(
                            candidate,
                            cleanStateSlug,
                            cleanDistrictSlug,
                            finalResourceScope,
                            finalCategorySlug,
                            finalSectionSlug,
                            finalContentArea,
                            isFree)) {
                exactDuplicate = candidate;
                break;
            }
        }

        if (exactDuplicate != null) {
            boolean needsUpdate = false;
            if (!canonicalState.getName().equals(exactDuplicate.getState())) {
                exactDuplicate.setState(canonicalState.getName());
                needsUpdate = true;
            }
            if (!cleanStateSlug.equalsIgnoreCase(exactDuplicate.getStateSlug())) {
                exactDuplicate.setStateSlug(cleanStateSlug);
                needsUpdate = true;
            }
            if (exactDuplicate.getStateName() != null && !canonicalState.getName().equals(exactDuplicate.getStateName())) {
                exactDuplicate.setStateName(canonicalState.getName());
                needsUpdate = true;
            }
            if (isStateScope) {
                if (!"general".equalsIgnoreCase(exactDuplicate.getDistrictSlug())) {
                    exactDuplicate.setDistrictSlug("general");
                    needsUpdate = true;
                }
                if (!"general".equalsIgnoreCase(exactDuplicate.getDistrict())) {
                    exactDuplicate.setDistrict("general");
                    needsUpdate = true;
                }
                if (!Product.SCOPE_STATE.equalsIgnoreCase(exactDuplicate.getResourceScope())) {
                    exactDuplicate.setResourceScope(Product.SCOPE_STATE);
                    needsUpdate = true;
                }
                if (!"STATE_CONTENT".equalsIgnoreCase(exactDuplicate.getContentArea())) {
                    exactDuplicate.setContentArea("STATE_CONTENT");
                    needsUpdate = true;
                }
                if (!finalCategory.equals(exactDuplicate.getCategory())) {
                    exactDuplicate.setCategory(finalCategory);
                    needsUpdate = true;
                }
                if (!finalCategorySlug.equals(exactDuplicate.getCategorySlug())) {
                    exactDuplicate.setCategorySlug(finalCategorySlug);
                    needsUpdate = true;
                }
                if (!finalSectionSlug.equals(exactDuplicate.getSectionSlug())) {
                    exactDuplicate.setSectionSlug(finalSectionSlug);
                    needsUpdate = true;
                }
                if (exactDuplicate.isFree() != isFree) {
                    exactDuplicate.setFree(isFree);
                    needsUpdate = true;
                }
                if (exactDuplicate.getPrice() == null || Double.compare(exactDuplicate.getPrice(), price) != 0) {
                    exactDuplicate.setPrice(price);
                    needsUpdate = true;
                }
            } else {
                if (!cleanDistrictSlug.equalsIgnoreCase(exactDuplicate.getDistrictSlug())) {
                    exactDuplicate.setDistrictSlug(cleanDistrictSlug);
                    needsUpdate = true;
                }
                if (canonicalDistrictName != null && !canonicalDistrictName.equalsIgnoreCase(exactDuplicate.getDistrict())) {
                    exactDuplicate.setDistrict(canonicalDistrictName);
                    needsUpdate = true;
                }
                if (canonicalDistrictName != null && exactDuplicate.getDistrictName() != null
                        && !canonicalDistrictName.equalsIgnoreCase(exactDuplicate.getDistrictName())) {
                    exactDuplicate.setDistrictName(canonicalDistrictName);
                    needsUpdate = true;
                }
                if (!Product.SCOPE_DISTRICT.equalsIgnoreCase(exactDuplicate.getResourceScope())) {
                    exactDuplicate.setResourceScope(Product.SCOPE_DISTRICT);
                    needsUpdate = true;
                }
                if (!finalContentArea.equalsIgnoreCase(exactDuplicate.getContentArea())) {
                    exactDuplicate.setContentArea(finalContentArea);
                    needsUpdate = true;
                }
                if (!finalCategory.equals(exactDuplicate.getCategory())) {
                    exactDuplicate.setCategory(finalCategory);
                    needsUpdate = true;
                }
                if (!finalCategorySlug.equals(exactDuplicate.getCategorySlug())) {
                    exactDuplicate.setCategorySlug(finalCategorySlug);
                    needsUpdate = true;
                }
                if (!finalSectionSlug.equals(exactDuplicate.getSectionSlug())) {
                    exactDuplicate.setSectionSlug(finalSectionSlug);
                    needsUpdate = true;
                }
                if (exactDuplicate.isFree() != isFree) {
                    exactDuplicate.setFree(isFree);
                    needsUpdate = true;
                }
                if (exactDuplicate.getPrice() == null || Double.compare(exactDuplicate.getPrice(), price) != 0) {
                    exactDuplicate.setPrice(price);
                    needsUpdate = true;
                }
            }
            if (!"Admin Direct Upload".equalsIgnoreCase(exactDuplicate.getSource())) {
                exactDuplicate.setSource("Admin Direct Upload");
                needsUpdate = true;
            }
            if (!Boolean.FALSE.equals(exactDuplicate.getImportedFromDrive())) {
                exactDuplicate.setImportedFromDrive(false);
                needsUpdate = true;
            }
            if (exactDuplicate.isArchived()) {
                exactDuplicate.setArchived(false);
                needsUpdate = true;
            }
            if (Boolean.TRUE.equals(exactDuplicate.getIsDeleted())) {
                exactDuplicate.setIsDeleted(false);
                needsUpdate = true;
            }
            if (!Boolean.TRUE.equals(exactDuplicate.getIsLatestVersion())) {
                exactDuplicate.setIsLatestVersion(true);
                needsUpdate = true;
            }
            if (exactDuplicate.getContentHash() == null || exactDuplicate.getContentHash().isBlank()) {
                exactDuplicate.setContentHash(contentHash);
                needsUpdate = true;
            }
            if (publish && !exactDuplicate.hasSyncedPublishedFlags()) {
                exactDuplicate.setPublished(true);
                exactDuplicate.setPublishedField(true);
                needsUpdate = true;
            }
            if (ensureCanonicalS3Key(exactDuplicate, cleanStateSlug, cleanDistrictSlug, isFree, originalFilename, ext, mimeType, fileBytes)) {
                needsUpdate = true;
            }
            if (needsUpdate) {
                exactDuplicate.setUpdatedAt(new Date());
                exactDuplicate = productRepo.save(exactDuplicate);
            }

            String currentLoc = formatDestination(exactDuplicate);
            log.info("ADMIN_RESOURCE_DUPLICATE: Destination match found for hash={}, state={}, scope={}, district={}, categorySlug={}. Idempotent return ID={}",
                    contentHash, cleanStateSlug, finalResourceScope, cleanDistrictSlug, finalCategorySlug, exactDuplicate.getId());
            return new ResourceUploadResult(
                    exactDuplicate,
                    true,
                    false,
                    "Resource already exists in the selected destination.",
                    null,
                    null,
                    currentLoc);
        }

        // Step B: Check for a LEGACY / ARCHIVED document at THIS SAME LOGICAL SCOPE to heal / reactivate
        Product documentToHeal = null;
        for (Product candidate : stateMatches) {
            if (isStateScope) {
                // Must be at the general/state scope of this state
                String distSlug = resolveEffectiveDistrictSlug(candidate);
                boolean isGeneralScope = "general".equalsIgnoreCase(distSlug) || distSlug == null || distSlug.isBlank() || "state".equalsIgnoreCase(distSlug);
                boolean isExplicitDistrict = candidate.getResourceScope() != null && Product.SCOPE_DISTRICT.equalsIgnoreCase(candidate.getResourceScope())
                        && !isGeneralScope;

                // District-scoped resources must NEVER be mutated or stolen by state-level uploads
                if (!isExplicitDistrict && isGeneralScope) {
                    boolean isArchivedOrUnpub = candidate.isArchived() || !candidate.hasSyncedPublishedFlags() || Boolean.TRUE.equals(candidate.getIsDeleted());
                    boolean hasLegacyScope = candidate.getRawResourceScope() == null || !Product.SCOPE_STATE.equalsIgnoreCase(candidate.getRawResourceScope());
                    boolean hasLegacyCategory = !Product.isStrictCanonicalCategory(candidate.getCategory()) || !Product.isStrictCanonicalSlug(candidate.getCategorySlug());
                    boolean isSameCategoryLegacyName = finalCategory.equalsIgnoreCase(Product.resolveCanonicalCategory(candidate.getCategory()))
                            && (!finalCategory.equalsIgnoreCase(candidate.getCategory()) || !finalCategorySlug.equalsIgnoreCase(candidate.getCategorySlug()));
                    boolean hasLegacyKey = candidate.getS3Key() == null || !candidate.getS3Key().startsWith("states/");

                    if (isArchivedOrUnpub || hasLegacyScope || hasLegacyCategory || isSameCategoryLegacyName || hasLegacyKey) {
                        documentToHeal = candidate;
                        break;
                    }
                }
            } else {
                // District scope: match this specific district & strict access tier ONLY (never cross-match Free vs Paid)
                String distSlug = resolveEffectiveDistrictSlug(candidate);
                String canonicalTargetDist = StateController.canonicalDistrictSlug(cleanDistrictSlug);
                boolean notExplicitStateScope = !candidate.isStateScope()
                        && !Product.SCOPE_STATE.equalsIgnoreCase(candidate.getRawResourceScope());
                if (notExplicitStateScope && canonicalTargetDist.equalsIgnoreCase(distSlug) && matchesLogicalTier(candidate, isFree)) {
                    boolean isArchivedOrUnpub = candidate.isArchived()
                            || !candidate.hasSyncedPublishedFlags()
                            || Boolean.TRUE.equals(candidate.getIsDeleted());
                    boolean hasLegacyMetadata = candidate.getRawResourceScope() == null
                            || !Product.SCOPE_DISTRICT.equalsIgnoreCase(candidate.getRawResourceScope())
                            || !finalCategory.equals(candidate.getCategory())
                            || !finalCategorySlug.equals(candidate.getCategorySlug())
                            || !finalContentArea.equalsIgnoreCase(candidate.getContentArea())
                            || candidate.getS3Key() == null
                            || !candidate.getS3Key().startsWith("states/" + cleanStateSlug + "/" + cleanDistrictSlug + "/");
                    if (isArchivedOrUnpub || hasLegacyMetadata) {
                        documentToHeal = candidate;
                        break;
                    }
                }
            }
        }

        if (documentToHeal != null) {
            Product existing = documentToHeal;
            String prevLocation = formatDestination(existing);
            String newLocation = formatDestination(canonicalState.getName(), cleanDistrictSlug, finalResourceScope, finalCategory);

            String healMessage = existing.isArchived()
                    ? "Archived resource reactivated and cataloged successfully."
                    : (isStateScope
                        ? "Existing resource reclassified into the selected state category."
                        : "Existing resource reclassified and updated successfully.");

            log.info("ADMIN_RESOURCE_HEAL: Healing/reactivating resource ID={} from '{}' to '{}'",
                    existing.getId(), prevLocation, newLocation);

            existing.setResourceScope(finalResourceScope);
            existing.setDistrictSlug(cleanDistrictSlug);
            existing.setDistrict(canonicalDistrictName);
            if (existing.getDistrictName() != null) {
                existing.setDistrictName(canonicalDistrictName);
            }
            existing.setState(canonicalState.getName());
            existing.setStateSlug(cleanStateSlug);
            if (existing.getStateName() != null) {
                existing.setStateName(canonicalState.getName());
            }
            existing.setContentArea(finalContentArea);
            existing.setCategory(finalCategory);
            existing.setCategorySlug(finalCategorySlug);
            existing.setSectionSlug(finalSectionSlug);
            existing.setFree(isFree);
            existing.setPrice(price);
            existing.setPublished(publish);
            existing.setPublishedField(publish);
            existing.setArchived(false);
            existing.setIsDeleted(false);
            existing.setIsLatestVersion(true);
            existing.setSource("Admin Direct Upload");
            existing.setImportedFromDrive(false);
            existing.setUpdatedAt(new Date());

            if (effectiveTitle != null && !effectiveTitle.isBlank()) {
                existing.setTitle(effectiveTitle);
                existing.setDisplayTitle(Product.stripExtension(effectiveTitle));
            }

            if (descriptionInput != null && !descriptionInput.isBlank()) {
                existing.setDescription(descriptionInput.trim());
            }

            if (existing.getContentHash() == null || existing.getContentHash().isBlank()) {
                existing.setContentHash(contentHash);
            }
            if (existing.getFileSize() == null || existing.getFileSize() == 0) {
                existing.setFileSize((long) fileBytes.length);
            }
            if (existing.getFileExtension() == null || existing.getFileExtension().isBlank()) {
                existing.setFileExtension(ext);
            }
            if (existing.getMimeType() == null || existing.getMimeType().isBlank()) {
                existing.setMimeType(mimeType);
            }
            if (existing.getContentType() == null || existing.getContentType().isBlank()) {
                existing.setContentType(contentType);
                existing.setType(contentType);
            }
            if (existing.getIngestionStatus() == null) {
                existing.setIngestionStatus(IngestionStatus.COMPLETED);
            }

            ensureCanonicalS3Key(existing, cleanStateSlug, cleanDistrictSlug, isFree, originalFilename, ext, mimeType, fileBytes);

            existing = productRepo.save(existing);
            return new ResourceUploadResult(existing, false, true, healMessage, prevLocation, newLocation, null);
        }

        // Step C: BRAND NEW CATALOG ENTRY (Distinct destination or new content)

        // 8. Generate Safe S3 Key
        String sanitizedFilename = sanitizeFilename(originalFilename);
        String tier = isFree ? "free" : "paid";

        String s3Key = "states/" + cleanStateSlug + "/" + cleanDistrictSlug + "/" + tier + "/" + sanitizedFilename;

        // Handle S3 key collision
        if (s3Service.objectExists(s3Key) || productRepo.existsByS3Key(s3Key)) {
            String nameWithoutExt = Product.stripExtension(sanitizedFilename);
            s3Key = "states/" + cleanStateSlug + "/" + cleanDistrictSlug + "/" + tier + "/" + nameWithoutExt + "_"
                    + System.currentTimeMillis() + "." + ext;
        }

        // 9. Upload to S3
        log.info("ADMIN_RESOURCE_UPLOAD_START: Uploading {} to S3 key={}", contentType, s3Key);
        try (InputStream inputStream = new ByteArrayInputStream(fileBytes)) {
            s3Service.uploadFileWithKey(inputStream, fileBytes.length, s3Key, mimeType);
        } catch (Exception e) {
            log.error("ADMIN_RESOURCE_S3_FAILURE: Failed to upload file to S3 key={}", s3Key, e);
            throw new RuntimeException("STORAGE_UPLOAD_FAILED: Failed to upload file to S3 storage", e);
        }

        // 10. Create and Save Product Document
        Product product = new Product();
        product.setTitle(effectiveTitle);
        product.setDisplayTitle(Product.stripExtension(effectiveTitle));
        product.setDescription(descriptionInput != null ? descriptionInput.trim() : "");
        product.setState(canonicalState.getName());
        product.setStateSlug(cleanStateSlug);
        product.setDistrict(canonicalDistrictName);
        product.setDistrictSlug(cleanDistrictSlug);
        product.setFree(isFree);
        product.setPrice(price);
        product.setCategory(finalCategory);
        product.setCategorySlug(finalCategorySlug);
        product.setSectionSlug(finalSectionSlug);
        product.setContentArea(isStateScope ? "STATE_CONTENT" : (isFree ? "FREE_DISTRICT_CONTENT" : "PAID_DISTRICT_RESOURCES"));
        product.setResourceScope(isStateScope ? Product.SCOPE_STATE : Product.SCOPE_DISTRICT);
        product.setS3Key(s3Key);
        product.setStorageKey(s3Key);
        product.setS3Url(s3Key);
        product.setContentHash(contentHash);
        product.setPublished(publish);
        product.setPublishedField(publish);
        product.setArchived(false);
        product.setIsDeleted(false);
        product.setIsLatestVersion(true);
        product.setSource("Admin Direct Upload");
        product.setImportedFromDrive(false);
        product.setOriginalFileName(originalFilename);
        product.setFileName(sanitizedFilename);
        product.setFileSize((long) fileBytes.length);
        product.setFileExtension(ext);
        product.setMimeType(mimeType);
        product.setContentType(contentType);
        product.setType(contentType);
        product.setIngestionStatus(IngestionStatus.COMPLETED);
        product.setCreatedAt(new Date());
        product.setUpdatedAt(new Date());

        try {
            product = productRepo.save(product);
            log.info("ADMIN_RESOURCE_UPLOAD_SUCCESS: Product saved ID={}, s3Key={}, state={}, district={}, type={}",
                    product.getId(), s3Key, cleanStateSlug, cleanDistrictSlug, contentType);
            return new ResourceUploadResult(product, false, "Resource uploaded and cataloged successfully.");
        } catch (Exception mongoEx) {
            log.error(
                    "ADMIN_RESOURCE_MONGO_FAILURE: Failed to save product to MongoDB after S3 upload. Attempting S3 compensation deletion for key={}",
                    s3Key, mongoEx);
            try {
                s3Service.deleteObject(s3Key);
                log.info("ADMIN_RESOURCE_COMPENSATION_SUCCESS: S3 object deleted successfully for key={}", s3Key);
            } catch (Exception compEx) {
                log.error(
                        "ADMIN_RESOURCE_COMPENSATION_FAILURE: CRITICAL - Failed to delete S3 object key '{}' during compensation! stateSlug={}, districtSlug={}, hash={}",
                        s3Key, cleanStateSlug, cleanDistrictSlug, contentHash, compEx);
            }
            throw new RuntimeException("RESOURCE_SAVE_FAILED: Failed to record resource in product catalog", mongoEx);
        }
    }

    public Product updatePublicationStatus(String id, boolean publish) {
        Product product = productRepo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Resource not found for ID: " + id));
        product.setPublished(publish);
        product.setUpdatedAt(new Date());
        return productRepo.save(product);
    }

    public Product archiveResource(String id) {
        Product product = productRepo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Resource not found for ID: " + id));
        product.setArchived(true);
        product.setPublished(false);
        product.setPublishedField(false);
        product.setUpdatedAt(new Date());
        return productRepo.save(product);
    }

    public Map<String, Object> hardDeleteResource(String id, boolean deleteFromS3) {
        Product product = productRepo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Resource not found for ID: " + id));

        java.util.Set<String> keysToCheck = collectKeys(List.of(product));
        productRepo.deleteById(id);

        int s3DeletedCount = deleteUnreferencedS3Keys(keysToCheck, deleteFromS3);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("deleted", true);
        result.put("s3DeletedCount", s3DeletedCount);
        return result;
    }

    public Map<String, Object> purgeResources(
            String scopeInput,
            String stateSlugInput,
            String districtSlugInput,
            String tierInput,
            String categoryInput,
            boolean deleteFromS3) {
        String cleanStateSlug = Product.generateSlug(stateSlugInput);
        if (cleanStateSlug == null || cleanStateSlug.isBlank() || "general".equalsIgnoreCase(cleanStateSlug)) {
            throw new IllegalArgumentException("INVALID_STATE: Valid stateSlug is required for purge.");
        }

        String normScope = scopeInput != null && !scopeInput.isBlank() ? scopeInput.trim().toUpperCase() : Product.SCOPE_DISTRICT;
        String normTier = tierInput != null && !tierInput.isBlank() ? tierInput.trim().toUpperCase() : "ALL";
        List<Product> candidates = findStateCandidateProducts(cleanStateSlug);
        List<Product> matched;

        if (Product.SCOPE_STATE.equals(normScope)) {
            String canonicalCategory = (categoryInput != null && !categoryInput.isBlank() && !"ALL".equalsIgnoreCase(categoryInput))
                    ? Product.resolveCanonicalCategory(categoryInput) : null;
            matched = candidates.stream()
                    .filter(p -> p != null
                            && cleanStateSlug.equalsIgnoreCase(resolveEffectiveStateSlug(p))
                            && (p.isStateScope() || Product.SCOPE_STATE.equalsIgnoreCase(p.getRawResourceScope()))
                            && (canonicalCategory == null || p.matchesCategory(canonicalCategory)))
                    .collect(Collectors.toList());
        } else if (Product.SCOPE_DISTRICT.equals(normScope)) {
            String cleanDistrictSlug = StateController.canonicalDistrictSlug(Product.generateSlug(districtSlugInput));
            if (cleanDistrictSlug == null || cleanDistrictSlug.isBlank() || "general".equalsIgnoreCase(cleanDistrictSlug) || "state".equalsIgnoreCase(cleanDistrictSlug)) {
                throw new IllegalArgumentException("INVALID_DISTRICT_SCOPE: Valid districtSlug is required for district purge.");
            }
            matched = candidates.stream()
                    .filter(p -> p != null
                            && cleanStateSlug.equalsIgnoreCase(resolveEffectiveStateSlug(p))
                            && !p.isStateScope()
                            && !Product.SCOPE_STATE.equalsIgnoreCase(p.getRawResourceScope())
                            && cleanDistrictSlug.equalsIgnoreCase(resolveEffectiveDistrictSlug(p))
                            && ("ALL".equals(normTier)
                                    || ("FREE".equals(normTier) && matchesLogicalTier(p, true))
                                    || ("PAID".equals(normTier) && matchesLogicalTier(p, false))))
                    .collect(Collectors.toList());
        } else {
            throw new IllegalArgumentException("INVALID_RESOURCE_SCOPE: Purge scope must be STATE or DISTRICT.");
        }

        java.util.Set<String> keysToCheck = collectKeys(matched);
        if (!matched.isEmpty()) {
            productRepo.deleteAll(matched);
        }
        int s3DeletedCount = deleteUnreferencedS3Keys(keysToCheck, deleteFromS3);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("deletedCount", matched.size());
        result.put("s3DeletedCount", s3DeletedCount);
        result.put("scope", normScope);
        result.put("stateSlug", cleanStateSlug);
        result.put("districtSlug", Product.SCOPE_STATE.equals(normScope) ? "general" : StateController.canonicalDistrictSlug(Product.generateSlug(districtSlugInput)));
        result.put("tier", normTier);
        return result;
    }

    private java.util.Set<String> collectKeys(List<Product> products) {
        java.util.Set<String> keys = new java.util.LinkedHashSet<>();
        for (Product p : products) {
            if (p == null) continue;
            if (p.getS3Key() != null && !p.getS3Key().isBlank()) keys.add(p.getS3Key());
            if (p.getStorageKey() != null && !p.getStorageKey().isBlank()) keys.add(p.getStorageKey());
        }
        return keys;
    }

    private int deleteUnreferencedS3Keys(java.util.Set<String> keys, boolean deleteFromS3) {
        if (!deleteFromS3 || keys.isEmpty()) return 0;
        int deleted = 0;
        for (String key : keys) {
            if (!productRepo.existsByS3Key(key) && !productRepo.existsByStorageKey(key)) {
                try {
                    s3Service.deleteObject(key);
                    deleted++;
                } catch (Exception e) {
                    log.warn("Failed deleting S3 object during purge/delete key={}: {}", key, e.getMessage());
                }
            }
        }
        return deleted;
    }

    public List<Product> getDistrictResources(String stateSlug, String districtSlug) {
        return getDistrictResources(stateSlug, districtSlug, null);
    }

    public List<Product> getDistrictResources(String stateSlug, String districtSlug, String tierInput) {
        String cleanStateSlug = Product.generateSlug(stateSlug);
        String cleanDistrictSlug = Product.generateSlug(districtSlug);

        List<Product> stateProducts = findStateCandidateProducts(cleanStateSlug);
        if (stateProducts.isEmpty()) {
            return java.util.Collections.emptyList();
        }

        boolean isStateLevel = cleanDistrictSlug == null || cleanDistrictSlug.isBlank()
                || "general".equalsIgnoreCase(cleanDistrictSlug) || "state".equalsIgnoreCase(cleanDistrictSlug);

        if (isStateLevel) {
            return stateProducts.stream()
                    .filter(p -> p != null
                            && cleanStateSlug.equalsIgnoreCase(resolveEffectiveStateSlug(p))
                            && p.isStateScope()
                            && !Boolean.TRUE.equals(p.isArchived())
                            && !Boolean.TRUE.equals(p.getIsDeleted()))
                    .collect(Collectors.toList());
        } else {
            String canonicalTargetDistrict = StateController.canonicalDistrictSlug(cleanDistrictSlug);
            String normTier = tierInput != null && !tierInput.isBlank() ? tierInput.trim().toUpperCase() : "ALL";
            return stateProducts.stream()
                    .filter(p -> isActiveDistrictProduct(p, cleanStateSlug)
                            && canonicalTargetDistrict.equalsIgnoreCase(resolveEffectiveDistrictSlug(p))
                            && ("ALL".equals(normTier)
                                    || ("FREE".equals(normTier) && p.matchesStrictTier(true))
                                    || ("PAID".equals(normTier) && p.matchesStrictTier(false))))
                    .collect(Collectors.toList());
        }
    }

    /**
     * Admin district listing for a state, counting all active (published and unpublished) district resources.
     */
    public List<StateController.DistrictInfo> getStateDistrictCounts(String stateSlug) {
        String cleanStateSlug = Product.generateSlug(stateSlug);
        State canonicalState = findCanonicalState(cleanStateSlug);

        Map<String, long[]> countsMap = new LinkedHashMap<>();
        Map<String, String> namesMap = new LinkedHashMap<>();

        for (Product p : findStateCandidateProducts(cleanStateSlug)) {
            if (!isActiveDistrictProduct(p, cleanStateSlug)) continue;
            String dSlug = resolveEffectiveDistrictSlug(p);
            if ("general".equalsIgnoreCase(dSlug) || "state".equalsIgnoreCase(dSlug)) continue;

            String rawName = p.getDistrict() != null && !p.getDistrict().isBlank() ? p.getDistrict() : p.getDistrictName();
            namesMap.putIfAbsent(dSlug, StateController.canonicalDistrictName(rawName, dSlug));

            boolean isFree = matchesLogicalTier(p, true);
            long[] c = countsMap.computeIfAbsent(dSlug, k -> new long[3]);
            c[0]++;
            if (isFree) c[1]++;
            else c[2]++;
        }

        Map<String, StateController.DistrictInfo> result = new LinkedHashMap<>();
        if (canonicalState != null && canonicalState.getDistricts() != null) {
            for (String rawDName : canonicalState.getDistricts()) {
                String cSlug = StateController.canonicalDistrictSlug(rawDName);
                String cName = StateController.canonicalDistrictName(rawDName, cSlug);
                long[] c = countsMap.getOrDefault(cSlug, new long[]{0L, 0L, 0L});
                result.put(cSlug, new StateController.DistrictInfo(cName, cSlug, c[0], c[1], c[2], false));
            }
        }
        for (Map.Entry<String, long[]> entry : countsMap.entrySet()) {
            String cSlug = entry.getKey();
            if (!result.containsKey(cSlug)) {
                long[] c = entry.getValue();
                result.put(cSlug, new StateController.DistrictInfo(
                        namesMap.getOrDefault(cSlug, cSlug), cSlug, c[0], c[1], c[2], false));
            }
        }
        return new ArrayList<>(result.values());
    }

    private boolean isActiveDistrictProduct(Product p, String cleanStateSlug) {
        return p != null
                && cleanStateSlug.equalsIgnoreCase(resolveEffectiveStateSlug(p))
                && !p.isStateScope()
                && !Product.SCOPE_STATE.equalsIgnoreCase(p.getResourceScope())
                && !Boolean.TRUE.equals(p.isArchived())
                && !Boolean.TRUE.equals(p.getIsDeleted());
    }

    private List<Product> findStateCandidateProducts(String cleanStateSlug) {
        if (cleanStateSlug == null || cleanStateSlug.isBlank()) {
            return java.util.Collections.emptyList();
        }
        Map<String, Product> merged = new LinkedHashMap<>();
        addCandidateProducts(merged, productRepo.findByStateSlug(cleanStateSlug));
        addCandidateProducts(merged, productRepo.findByStateSlugIgnoreCase(cleanStateSlug));
        addCandidateProducts(merged, productRepo.findByS3KeyStartingWith("states/" + cleanStateSlug + "/"));
        addCandidateProducts(merged, productRepo.findByS3KeyStartingWith(cleanStateSlug + "/"));
        return new ArrayList<>(merged.values());
    }

    private void addCandidateProducts(Map<String, Product> target, List<Product> candidates) {
        if (candidates == null) {
            return;
        }
        for (Product p : candidates) {
            if (p != null) {
                String key = p.getId() != null ? p.getId() : ("obj-" + System.identityHashCode(p));
                target.putIfAbsent(key, p);
            }
        }
    }

    private String resolveEffectiveStateSlug(Product p) {
        if (p == null) {
            return "general";
        }
        if (p.getStateSlug() != null && !p.getStateSlug().isBlank() && !"general".equalsIgnoreCase(p.getStateSlug())) {
            return Product.generateSlug(p.getStateSlug());
        }
        if (p.getState() != null && !p.getState().isBlank() && !"general".equalsIgnoreCase(p.getState())) {
            return Product.generateSlug(p.getState());
        }
        if (p.getStateName() != null && !p.getStateName().isBlank() && !"general".equalsIgnoreCase(p.getStateName())) {
            return Product.generateSlug(p.getStateName());
        }
        String key = p.getS3Key() != null && !p.getS3Key().isBlank() ? p.getS3Key() : p.getStorageKey();
        if (key != null && !key.isBlank()) {
            String normalized = key.replace('\\', '/').replaceAll("^/+", "");
            String[] parts = normalized.split("/");
            if (parts.length >= 3 && "states".equalsIgnoreCase(parts[0])) {
                return Product.generateSlug(parts[1]);
            }
            if (parts.length >= 3
                    && !"question-bank".equalsIgnoreCase(parts[0])
                    && !"qb".equalsIgnoreCase(parts[0])
                    && !"free-resources".equalsIgnoreCase(parts[0])) {
                return Product.generateSlug(parts[0]);
            }
        }
        return "general";
    }

    private String resolveEffectiveDistrictSlug(Product p) {
        if (p == null) {
            return "general";
        }
        if (p.getDistrictSlug() != null && !p.getDistrictSlug().isBlank()
                && !"general".equalsIgnoreCase(p.getDistrictSlug())) {
            return StateController.canonicalDistrictSlug(p.getDistrictSlug());
        }
        if (p.getDistrict() != null && !p.getDistrict().isBlank()
                && !"general".equalsIgnoreCase(p.getDistrict())) {
            return StateController.canonicalDistrictSlug(p.getDistrict());
        }
        if (p.getDistrictName() != null && !p.getDistrictName().isBlank()
                && !"general".equalsIgnoreCase(p.getDistrictName())) {
            return StateController.canonicalDistrictSlug(p.getDistrictName());
        }
        String key = p.getS3Key() != null && !p.getS3Key().isBlank() ? p.getS3Key() : p.getStorageKey();
        if (key != null && !key.isBlank()) {
            String normalized = key.replace('\\', '/').replaceAll("^/+", "");
            String[] parts = normalized.split("/");
            if (parts.length >= 5 && "states".equalsIgnoreCase(parts[0])
                    && ("free".equalsIgnoreCase(parts[3]) || "paid".equalsIgnoreCase(parts[3]))) {
                return StateController.canonicalDistrictSlug(parts[2]);
            }
            if (parts.length >= 4 && ("free".equalsIgnoreCase(parts[2]) || "paid".equalsIgnoreCase(parts[2]))) {
                return StateController.canonicalDistrictSlug(parts[1]);
            }
        }
        return "general";
    }

    private boolean ensureCanonicalS3Key(
            Product product,
            String cleanStateSlug,
            String cleanDistrictSlug,
            boolean isFree,
            String originalFilename,
            String ext,
            String mimeType,
            byte[] fileBytes) {
        boolean updated = false;
        String tier = isFree ? "free" : "paid";
        String expectedPrefix = "states/" + cleanStateSlug + "/" + cleanDistrictSlug + "/" + tier + "/";
        String targetS3Key = product.getS3Key();

        if (targetS3Key == null || targetS3Key.isBlank() || !targetS3Key.startsWith(expectedPrefix)) {
            String sanitizedFilename = sanitizeFilename(originalFilename);
            String candidateKey = expectedPrefix + sanitizedFilename;
            try {
                boolean existsInS3 = s3Service.objectExists(candidateKey);
                if (!existsInS3 && productRepo.existsByS3Key(candidateKey)) {
                    String nameWithoutExt = Product.stripExtension(sanitizedFilename);
                    candidateKey = expectedPrefix + nameWithoutExt + "_" + System.currentTimeMillis() + "." + ext;
                    existsInS3 = s3Service.objectExists(candidateKey);
                }
                if (!existsInS3) {
                    try (InputStream inputStream = new ByteArrayInputStream(fileBytes)) {
                        s3Service.uploadFileWithKey(inputStream, fileBytes.length, candidateKey, mimeType);
                    }
                }
                targetS3Key = candidateKey;
                product.setS3Key(targetS3Key);
                updated = true;
            } catch (Exception e) {
                log.warn("S3 upload for canonical key on healed resource encountered warning: {}", e.getMessage());
            }
        }

        if (targetS3Key != null && !targetS3Key.isBlank()) {
            if (!targetS3Key.equals(product.getStorageKey())) {
                product.setStorageKey(targetS3Key);
                updated = true;
            }
            if (product.getS3Url() == null || product.getS3Url().isBlank()
                    || product.getS3Url().contains("amazonaws.com/")
                    || !targetS3Key.equals(product.getS3Url())) {
                product.setS3Url(targetS3Key);
                updated = true;
            }
        }
        return updated;
    }

    public State findCanonicalState(String stateSlug) {
        if (stateSlug == null || stateSlug.isBlank())
            return null;
        String cleanSlug = Product.generateSlug(stateSlug);

        // Direct ID lookup
        Optional<State> byId = stateRepo.findById(cleanSlug);
        if (byId.isPresent())
            return byId.get();

        // Scan all states in repository
        List<State> allStates = stateRepo.findAll();
        for (State s : allStates) {
            if (s.getId() != null && s.getId().equalsIgnoreCase(cleanSlug))
                return s;
            if (s.getName() != null && Product.generateSlug(s.getName()).equals(cleanSlug))
                return s;
            if (s.getCode() != null && s.getCode().equalsIgnoreCase(cleanSlug))
                return s;
        }
        return null;
    }

    public String findCanonicalDistrict(State state, String districtSlug) {
        if (state == null || state.getDistricts() == null || districtSlug == null || districtSlug.isBlank())
            return null;
        String cleanSlug = Product.generateSlug(districtSlug);

        for (String d : state.getDistricts()) {
            if (Product.generateSlug(d).equals(cleanSlug) || d.equalsIgnoreCase(districtSlug)) {
                return d;
            }
        }
        return null;
    }

    public static void validateFile(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("INVALID_FILE: Uploaded file is empty.");
        }
        if (file.getSize() > MAX_FILE_SIZE_BYTES) {
            throw new IllegalArgumentException("FILE_TOO_LARGE: File size exceeds maximum limit of 50MB.");
        }

        String originalFilename = file.getOriginalFilename();
        String ext = Product.getFileExtension(originalFilename);
        if (ext.isBlank() || !ALLOWED_EXTENSIONS.contains(ext)) {
            throw new IllegalArgumentException("UNSUPPORTED_FORMAT: Extension '." + ext
                    + "' is not supported. Allowed formats: PDF, DOC, DOCX, PNG, JPG, JPEG, WEBP, MP3, WAV, M4A, AAC, OGG, MP4.");
        }

        String mimeType = file.getContentType();
        if (mimeType != null && !mimeType.isBlank()) {
            String lowerMime = mimeType.toLowerCase();
            boolean mimeValid = lowerMime.startsWith("image/") ||
                    lowerMime.startsWith("audio/") ||
                    lowerMime.startsWith("video/") ||
                    lowerMime.equals("application/pdf") ||
                    lowerMime.equals("application/msword") ||
                    lowerMime.equals("application/vnd.openxmlformats-officedocument.wordprocessingml.document") ||
                    lowerMime.equals("application/ogg") ||
                    lowerMime.equals("application/x-zip-compressed") ||
                    lowerMime.equals("application/octet-stream");
            if (!mimeValid) {
                throw new IllegalArgumentException(
                        "UNSUPPORTED_MIME: Content-Type '" + mimeType + "' is not supported.");
            }
        }

        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new IllegalArgumentException("INVALID_FILE: Unable to read file content.");
        }

        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException("INVALID_FILE: Uploaded file content is empty.");
        }

        if (!isValidMagicBytes(bytes, ext)) {
            throw new IllegalArgumentException(
                    "INVALID_FILE_SIGNATURE: File header signature does not match extension '." + ext + "'.");
        }
    }

    public static boolean isValidPdfBytes(byte[] bytes) {
        return isValidMagicBytes(bytes, "pdf");
    }

    public static boolean isValidMagicBytes(byte[] bytes, String ext) {
        if (bytes == null || bytes.length < 4)
            return false;
        String e = ext != null ? ext.toLowerCase() : "";

        switch (e) {
            case "pdf":
                return bytes[0] == 0x25 && bytes[1] == 0x50 && bytes[2] == 0x44 && bytes[3] == 0x46;

            case "png":
                return (bytes[0] & 0xFF) == 0x89 && bytes[1] == 0x50 && bytes[2] == 0x4E && bytes[3] == 0x47;

            case "jpg":
            case "jpeg":
                return (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8 && (bytes[2] & 0xFF) == 0xFF;

            case "webp":
                if (bytes.length < 12)
                    return true;
                return bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F' &&
                        bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P';

            case "wav":
                if (bytes.length < 12)
                    return true;
                return bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F' &&
                        bytes[8] == 'W' && bytes[9] == 'A' && bytes[10] == 'V' && bytes[11] == 'E';

            case "ogg":
                return bytes[0] == 'O' && bytes[1] == 'g' && bytes[2] == 'g' && bytes[3] == 'S';

            case "mp4":
            case "m4a":
                if (bytes.length >= 8 && bytes[4] == 'f' && bytes[5] == 't' && bytes[6] == 'y' && bytes[7] == 'p') {
                    return true;
                }
                if (bytes[0] == 'I' && bytes[1] == 'D' && bytes[2] == '3') {
                    return true;
                }
                return bytes.length > 16;

            case "mp3":
                if (bytes[0] == 'I' && bytes[1] == 'D' && bytes[2] == '3')
                    return true;
                if ((bytes[0] & 0xFF) == 0xFF && ((bytes[1] & 0xE0) == 0xE0))
                    return true;
                return bytes.length > 16;

            case "aac":
                if (bytes[0] == 'I' && bytes[1] == 'D' && bytes[2] == '3')
                    return true;
                if ((bytes[0] & 0xFF) == 0xFF && ((bytes[1] & 0xF0) == 0xF0))
                    return true;
                return bytes.length > 16;

            default:
                return true;
        }
    }

    public static String calculateSha256(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashBytes = digest.digest(bytes);
            return HexFormat.of().formatHex(hashBytes);
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("SHA-256 algorithm not available", e);
        }
    }

    public static String sanitizeFilename(String filename) {
        if (filename == null || filename.isBlank())
            return "document.pdf";

        // Strip path separators to prevent path traversal attacks
        String nameOnly = filename.replaceAll(".*[/\\\\]", "").trim();
        nameOnly = nameOnly.replaceAll("\\.\\.", ""); // strip ..

        int lastDot = nameOnly.lastIndexOf('.');
        String baseName = lastDot > 0 ? nameOnly.substring(0, lastDot) : nameOnly;
        String ext = lastDot > 0 ? nameOnly.substring(lastDot + 1).toLowerCase() : "pdf";
        if (!ALLOWED_EXTENSIONS.contains(ext)) {
            ext = "pdf";
        }

        String cleanBase = baseName.replaceAll("[^a-zA-Z0-9.-]", "_").replaceAll("_+", "_");
        if (cleanBase.isBlank())
            cleanBase = "document";

        return cleanBase + "." + ext;
    }

    public static boolean isExactDestinationMatch(
            Product existing,
            String targetStateSlug,
            String targetDistrictSlug,
            String targetResourceScope,
            String targetCategorySlug,
            String targetSectionSlug,
            String targetContentArea,
            boolean targetIsFree) {
        if (existing == null) {
            return false;
        }

        if (existing.isArchived() || Boolean.TRUE.equals(existing.getIsDeleted()) || !existing.hasSyncedPublishedFlags()) {
            return false;
        }
        if (existing.getS3Key() == null || !existing.getS3Key().startsWith("states/")) {
            return false;
        }

        // 1. State Slug Normalization & Match
        String normExistingState = Product.generateSlug(existing.getStateSlug());
        String normTargetState = Product.generateSlug(targetStateSlug);
        if (normExistingState == null || !normExistingState.equalsIgnoreCase(normTargetState)) {
            return false;
        }

        // 2. Resource Scope Normalization & Match
        String rawScope = existing.getRawResourceScope();
        if (rawScope == null || rawScope.isBlank()) {
            return false; // Legacy/missing scope must be healed
        }
        String existingScope = existing.getResourceScope();
        if (existingScope == null || existingScope.isBlank()) {
            return false; // Legacy/missing scope must be healed
        }
        String normExistingScope = existingScope.trim().toUpperCase();
        String normTargetScope = targetResourceScope != null ? targetResourceScope.trim().toUpperCase() : "";
        if (!normExistingScope.equalsIgnoreCase(normTargetScope)) {
            return false;
        }

        // 3. District Slug Normalization & Match
        boolean isStateScope = Product.SCOPE_STATE.equalsIgnoreCase(normTargetScope);
        String normTargetDistrict = isStateScope ? "general" : Product.generateSlug(targetDistrictSlug);
        String existingDistSlug = Product.generateSlug(existing.getDistrictSlug());
        String normExistingDistrict = isStateScope ? (existingDistSlug == null || existingDistSlug.isBlank() ? "general" : existingDistSlug) : existingDistSlug;
        if (normExistingDistrict == null || !normExistingDistrict.equalsIgnoreCase(normTargetDistrict)) {
            return false;
        }

        // 4. Category Slug Normalization & Match
        if (isStateScope && (!Product.isStrictCanonicalCategory(existing.getCategory()) || !Product.isStrictCanonicalSlug(existing.getCategorySlug()))) {
            return false; // Legacy category must be healed to canonical name
        }
        String normTargetCategorySlug = isStateScope
                ? Product.resolveCanonicalCategorySlug(targetCategorySlug)
                : (targetIsFree ? "free" : "paid");
        String normExistingCategorySlug = isStateScope
                ? Product.resolveCanonicalCategorySlug(existing.getCategorySlug() != null ? existing.getCategorySlug() : existing.getCategory())
                : (existing.isFree() ? "free" : "paid");
        if (normTargetCategorySlug == null || !normTargetCategorySlug.equalsIgnoreCase(normExistingCategorySlug)) {
            return false;
        }

        // 5. Section Slug Match (for state-level content)
        if (isStateScope) {
            String normTargetSectionSlug = Product.resolveCanonicalCategorySlug(
                    targetSectionSlug != null && !targetSectionSlug.isBlank() ? targetSectionSlug : targetCategorySlug);
            String rawExistingSection = existing.getSectionSlug() != null && !existing.getSectionSlug().isBlank()
                    ? existing.getSectionSlug()
                    : (existing.getCategorySlug() != null && !existing.getCategorySlug().isBlank() ? existing.getCategorySlug() : existing.getCategory());
            String normExistingSectionSlug = Product.resolveCanonicalCategorySlug(rawExistingSection);
            if (normTargetSectionSlug == null || !normTargetSectionSlug.equalsIgnoreCase(normExistingSectionSlug)) {
                return false;
            }
        }

        // 6. Content Area Match
        String normTargetContentArea = targetContentArea != null ? targetContentArea.trim() : "";
        String normExistingContentArea = existing.getContentArea() != null ? existing.getContentArea().trim() : "";
        if (!normExistingContentArea.isBlank() && !normTargetContentArea.equalsIgnoreCase(normExistingContentArea)) {
            return false;
        }

        // 7. Free / Paid Access Tier Match
        if (!isStateScope) {
            if (!existing.hasConsistentKeyAndTier() || !existing.matchesStrictTier(targetIsFree)) {
                return false;
            }
        } else if (existing.isFree() != targetIsFree) {
            return false;
        }

        return true;
    }

    public static boolean matchesLogicalTier(Product p, boolean targetIsFree) {
        if (p == null) return false;
        String key = (p.getS3Key() != null && !p.getS3Key().isBlank()) ? p.getS3Key() : p.getStorageKey();
        Boolean keyTier = Product.inferTierIsFreeFromS3Key(key);
        if (keyTier != null) {
            return keyTier.booleanValue() == targetIsFree;
        }
        String cat = p.getCategorySlug() != null && !p.getCategorySlug().isBlank() ? p.getCategorySlug() : p.getCategory();
        if (cat != null && !cat.isBlank()) {
            String lower = cat.trim().toLowerCase();
            if ("free".equals(lower) || "free-resources".equals(lower) || "free resources".equals(lower)) {
                return targetIsFree;
            }
            if ("paid".equals(lower) || "paid-resources".equals(lower) || "paid resources".equals(lower)) {
                return !targetIsFree;
            }
        }
        if ("FREE_DISTRICT_CONTENT".equalsIgnoreCase(p.getContentArea())) {
            return targetIsFree;
        }
        if ("PAID_DISTRICT_RESOURCES".equalsIgnoreCase(p.getContentArea())) {
            return !targetIsFree;
        }
        return p.isFree() == targetIsFree;
    }

    public static String formatDestination(String state, String districtSlug, String scope, String category) {
        String stateDisplay = (state != null && !state.isBlank()) ? state : "State";
        boolean isState = Product.SCOPE_STATE.equalsIgnoreCase(scope) || "general".equalsIgnoreCase(districtSlug);
        if (isState) {
            String catDisplay = (category != null && !category.isBlank()) ? category : "State Materials";
            return stateDisplay + " → " + catDisplay;
        } else {
            String distDisplay = (districtSlug != null && !districtSlug.isBlank()) ? districtSlug : "District";
            String tierDisplay = (category != null && !category.isBlank()) ? category : "Materials";
            return stateDisplay + " → " + distDisplay + " (" + tierDisplay + ")";
        }
    }

    public static String formatDestination(Product p) {
        if (p == null) return "Unknown";
        String stateDisplay = p.getState() != null && !p.getState().isBlank() ? p.getState() : p.getStateSlug();
        boolean isState = p.isStateScope() || "general".equalsIgnoreCase(p.getDistrictSlug()) || Product.SCOPE_STATE.equalsIgnoreCase(p.getResourceScope());
        if (isState) {
            String cat = p.getCategory() != null && !p.getCategory().isBlank() ? p.getCategory() : p.getCategorySlug();
            return (stateDisplay != null ? stateDisplay : "") + " → " + (cat != null ? cat : "State Materials");
        } else {
            String dist = p.getDistrict() != null && !p.getDistrict().isBlank() ? p.getDistrict() : p.getDistrictSlug();
            String tier = p.getCategory() != null && !p.getCategory().isBlank() ? p.getCategory() : (p.isFree() ? "Free" : "Paid");
            return (stateDisplay != null ? stateDisplay : "") + " → " + (dist != null ? dist : "District") + " (" + tier + ")";
        }
    }

    public static class ResourceUploadResult {
        private final Product product;
        private final boolean isDuplicate;
        private final boolean isReclassified;
        private final String message;
        private final String previousDestination;
        private final String newDestination;
        private final String currentDestination;

        public ResourceUploadResult(Product product, boolean isDuplicate, String message) {
            this(product, isDuplicate, false, message, null, null, null);
        }

        public ResourceUploadResult(Product product, boolean isDuplicate, boolean isReclassified, String message) {
            this(product, isDuplicate, isReclassified, message, null, null, null);
        }

        public ResourceUploadResult(Product product, boolean isDuplicate, boolean isReclassified, String message,
                                    String previousDestination, String newDestination, String currentDestination) {
            this.product = product;
            this.isDuplicate = isDuplicate;
            this.isReclassified = isReclassified;
            this.message = message;
            this.previousDestination = previousDestination;
            this.newDestination = newDestination;
            this.currentDestination = currentDestination;
        }

        public Product getProduct() {
            return product;
        }

        public boolean isDuplicate() {
            return isDuplicate;
        }

        public boolean isReclassified() {
            return isReclassified;
        }

        public String getMessage() {
            return message;
        }

        public String getPreviousDestination() {
            return previousDestination;
        }

        public String getNewDestination() {
            return newDestination;
        }

        public String getCurrentDestination() {
            return currentDestination;
        }
    }
}
