package com.bodhganga.bodhganga.services;

import com.google.api.services.drive.model.File;
import com.bodhganga.bodhganga.entity.Product;
import com.bodhganga.bodhganga.entity.IngestionStatus;
import com.bodhganga.bodhganga.repo.ProductRepo;
import com.bodhganga.bodhganga.util.ProductMetadataUtil;
import com.bodhganga.bodhganga.util.ProductMetadataUtil.HierarchicalMetadata;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

@Component
public class DriveToS3PipelineTask {

    private static final Logger log = LoggerFactory.getLogger(DriveToS3PipelineTask.class);

    private final GoogleDriveSyncService googleDriveSyncService;
    private final S3Service s3Service;
    private final ProductRepo productRepo;
    private final MongoTemplate mongoTemplate;

    private final AtomicBoolean isRunning = new AtomicBoolean(false);
    private volatile Date lastRun;
    private final AtomicInteger filesProcessed = new AtomicInteger(0);
    private final AtomicInteger filesUploaded = new AtomicInteger(0);
    private final AtomicInteger filesFailed = new AtomicInteger(0);
    private final AtomicInteger filesSkipped = new AtomicInteger(0);
    private final AtomicInteger duplicatesFound = new AtomicInteger(0);
    private final AtomicLong syncDurationMs = new AtomicLong(0);

    private static final List<String> SUPPORTED_EXTENSIONS = List.of(
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
            "png", "jpg", "jpeg", "webp",
            "mp3", "m4a", "wav", "ogg", "aac", "flac",
            "mp4", "avi", "mkv", "mov",
            "zip", "txt");

    /**
     * Backward compatibility wrapper.
     * Metadata parsing now lives in ProductMetadataUtil.
     */
    public static String normalizeName(String name) {
        return ProductMetadataUtil.normalizeName(name);
    }

    public DriveToS3PipelineTask(GoogleDriveSyncService googleDriveSyncService,
            S3Service s3Service,
            ProductRepo productRepo,
            MongoTemplate mongoTemplate) {
        this.googleDriveSyncService = googleDriveSyncService;
        this.s3Service = s3Service;
        this.productRepo = productRepo;
        this.mongoTemplate = mongoTemplate;
    }

    @Value("${google.drive.source-folder-id:${QB_SOURCE_FOLDER_ID:#{null}}}")
    private String sourceFolderId;

    @Value("${google.drive.archive-folder-id:${QB_ARCHIVE_FOLDER_ID:#{null}}}")
    private String archiveFolderId;

    @Value("${google.drive.pipeline.enabled:${QB_PIPELINE_ENABLED:false}}")
    private boolean pipelineEnabled;

    @jakarta.annotation.PostConstruct
    public void validateStartup() {
        boolean driveConfigured = googleDriveSyncService.isConfigured();
        boolean s3Configured = s3Service != null && s3Service.getBucketName() != null
                && !s3Service.getBucketName().isEmpty();
        boolean mongoConnected = false;
        try {
            mongoTemplate.executeCommand("{ping: 1}");
            mongoConnected = true;
        } catch (Exception e) {
            log.error("MongoDB connection check failed: {}", e.getMessage());
        }

        log.info("[GENERIC PIPELINE] Google Drive configured: {}", driveConfigured);
        log.info("[GENERIC PIPELINE] S3 configured: {}", s3Configured);
        log.info("[GENERIC PIPELINE] Mongo connected: {}", mongoConnected);
        log.info("[GENERIC PIPELINE] Pipeline enabled: {}", pipelineEnabled);
        log.info("[GENERIC PIPELINE] Source folder ID: {}", sourceFolderId);
        log.info("[GENERIC PIPELINE] Archive folder ID: {}", archiveFolderId);

        if (pipelineEnabled) {
            boolean canRun = true;
            if (!driveConfigured) {
                log.warn("Google Drive not configured");
                canRun = false;
            }
            if (!s3Configured) {
                log.warn("S3 not configured");
                canRun = false;
            }
            if (!mongoConnected) {
                log.warn("MongoDB not connected");
                canRun = false;
            }
            if (sourceFolderId == null || sourceFolderId.isBlank()) {
                log.warn("Source folder ID missing");
                canRun = false;
            }
            if (archiveFolderId == null || archiveFolderId.isBlank()) {
                log.warn("Archive folder ID missing");
                canRun = false;
            }
            if (!canRun) {
                log.warn("Pipeline prerequisites not met. Pipeline will NOT run automatically.");
                pipelineEnabled = false;
            }
        }
    }

    public boolean isRunning() {
        return isRunning.get();
    }

    public Date getLastRun() {
        return lastRun;
    }

    public int getFilesProcessed() {
        return filesProcessed.get();
    }

    public int getFilesUploaded() {
        return filesUploaded.get();
    }

    public int getFilesFailed() {
        return filesFailed.get();
    }

    public int getFilesSkipped() {
        return filesSkipped.get();
    }

    public int getDuplicatesFound() {
        return duplicatesFound.get();
    }

    public long getSyncDurationMs() {
        return syncDurationMs.get();
    }

    @Scheduled(fixedDelay = 600000)
    public void syncDriveToS3() {
        syncDriveToS3(false);
    }

    public void syncDriveToS3(boolean force) {
        if (!force && (!pipelineEnabled || !googleDriveSyncService.isConfigured() || sourceFolderId == null)) {
            log.info("[GENERIC PIPELINE] Sync skipped.");
            return;
        }
        if (force && (!googleDriveSyncService.isConfigured() || sourceFolderId == null)) {
            throw new IllegalStateException(
                    "Google Drive sync service is not configured or source folder ID is missing.");
        }
        if (!isRunning.compareAndSet(false, true)) {
            log.warn("[GENERIC PIPELINE] Pipeline already running.");
            if (force)
                throw new IllegalStateException("Pipeline sync is already running.");
            return;
        }

        long startTime = System.currentTimeMillis();
        log.info("[GENERIC PIPELINE] STARTED - forced={}", force);
        filesProcessed.set(0);
        filesUploaded.set(0);
        filesFailed.set(0);
        filesSkipped.set(0);
        duplicatesFound.set(0);

        Set<String> scannedDriveFileIds = Collections.synchronizedSet(new HashSet<>());
        java.util.concurrent.atomic.AtomicBoolean scanHadErrors = new java.util.concurrent.atomic.AtomicBoolean(false);

        try {
            traverseAndSync(sourceFolderId, "BodhGanga", new ArrayList<>(), scannedDriveFileIds, scanHadErrors);

            // Delete Synchronization Pass
            performDeleteSync(scannedDriveFileIds, scanHadErrors.get());

            lastRun = new Date();
            syncDurationMs.set(System.currentTimeMillis() - startTime);
            log.info("[GENERIC PIPELINE] COMPLETED in {} ms - uploaded={}, skipped={}, failed={}, duplicates={}",
                    syncDurationMs.get(), filesUploaded.get(), filesSkipped.get(), filesFailed.get(),
                    duplicatesFound.get());
        } catch (Exception e) {
            log.error("[GENERIC PIPELINE] FAILED: {}", e.getMessage(), e);
            if (force)
                throw new RuntimeException("Error during Drive to S3 sync: " + e.getMessage(), e);
        } finally {
            isRunning.set(false);
        }
    }

    private static boolean isProtectedFromUnpublish(Product p) {
        return p != null && (p.isAdminManaged() || p.isPublished());
    }

    private boolean isDestinationManagedByAdmin(String stateSlug, String districtSlug) {
        if (stateSlug == null || stateSlug.isBlank()) return false;
        List<Product> stateProducts = productRepo.findByStateSlugIgnoreCase(stateSlug);
        if (stateProducts == null || stateProducts.isEmpty()) return false;
        String targetDist = (districtSlug == null || districtSlug.isBlank()) ? "general" : districtSlug;
        return stateProducts.stream().anyMatch(p ->
                p != null
                        && !Boolean.TRUE.equals(p.getIsDeleted())
                        && !p.isArchived()
                        && "Admin Direct Upload".equalsIgnoreCase(p.getSource())
                        && targetDist.equalsIgnoreCase(
                                p.getDistrictSlug() != null && !p.getDistrictSlug().isBlank() ? p.getDistrictSlug() : "general"));
    }

    private void performDeleteSync(Set<String> scannedDriveFileIds, boolean scanHadErrors) {
        if (scanHadErrors || scannedDriveFileIds == null || scannedDriveFileIds.isEmpty()) {
            log.warn("[DELETE SYNC] Skipping deletion pass because Drive scan was empty or encountered errors (scanHadErrors={}).",
                    scanHadErrors);
            return;
        }
        log.info("[DELETE SYNC] Checking for deleted Google Drive files...");
        List<Product> activeDriveProducts = productRepo.findByImportedFromDrive(true);
        int deletedCount = 0;

        for (Product p : activeDriveProducts) {
            if (Boolean.TRUE.equals(p.getIsDeleted()))
                continue;
            if (isProtectedFromUnpublish(p)) {
                continue;
            }
            String driveId = p.getGoogleDriveFileId();
            if (driveId != null && !driveId.isBlank() && !scannedDriveFileIds.contains(driveId)) {
                log.info("[DELETE SYNC] Drive file removed, soft-deleting Mongo record: {} (Drive ID: {})",
                        p.getFileName(), driveId);
                p.setIsDeleted(true);
                p.setPublished(false);
                p.setPublishedField(false);
                p.setIngestionStatus(IngestionStatus.DELETED);
                p.setUpdatedAt(new Date());
                productRepo.save(p);
                deletedCount++;
            }
        }
        log.info("[DELETE SYNC] Synchronized {} deletions.", deletedCount);
    }

    /**
     * Recursive folder traversal with unlimited depth & pagination.
     */
    private void traverseAndSync(String folderId, String folderName, List<String> folderPath,
            Set<String> scannedDriveFileIds, java.util.concurrent.atomic.AtomicBoolean scanHadErrors) {
        log.info("[GENERIC PIPELINE] FOLDER: {} ({}) Path: {}", folderName, folderId, folderPath);
        try {
            List<File> items = googleDriveSyncService.listFilesInFolder(folderId);
            if (items == null) {
                scanHadErrors.set(true);
                return;
            }

            for (File item : items) {
                String mimeType = item.getMimeType();
                if ("application/vnd.google-apps.folder".equals(mimeType)) {
                    List<String> nextPath = new ArrayList<>(folderPath);
                    nextPath.add(item.getName());
                    traverseAndSync(item.getId(), item.getName(), nextPath, scannedDriveFileIds, scanHadErrors);
                } else {
                    try {
                        scannedDriveFileIds.add(item.getId());
                        processFile(item, folderId, folderPath);
                    } catch (Exception e) {
                        log.error("[GENERIC PIPELINE] Failed processing file {}: {}", item.getName(), e.getMessage());
                    }
                }
            }
        } catch (Exception e) {
            scanHadErrors.set(true);
            log.error("[GENERIC PIPELINE] Error scanning folder {} ({}): {}", folderName, folderId, e.getMessage());
        }
    }

    private void processFile(File file, String parentFolderId, List<String> folderPath) throws Exception {
        filesProcessed.incrementAndGet();
        String fileName = file.getName();
        log.info("[GENERIC PIPELINE] FILE: {} (Drive ID: {})", fileName, file.getId());

        String mimeType = file.getMimeType();
        boolean isGoogleDoc = mimeType != null && (mimeType.equals("application/vnd.google-apps.document") ||
                mimeType.equals("application/vnd.google-apps.spreadsheet") ||
                mimeType.equals("application/vnd.google-apps.presentation"));
        String targetMimeType = isGoogleDoc ? "application/pdf" : mimeType;

        if (isGoogleDoc && fileName != null && !fileName.toLowerCase().endsWith(".pdf")) {
            fileName = fileName + ".pdf";
        }

        String fileExtension = Product.getFileExtension(fileName);
        if (!SUPPORTED_EXTENSIONS.contains(fileExtension)) {
            log.info("[PIPELINE][NON_RESOURCE][SKIPPED] Unsupported extension: {} - skipping: {}", fileExtension,
                    fileName);
            filesSkipped.incrementAndGet();
            return;
        }

        // ── Extract Hierarchical Metadata (ItemType, State, NavbarCategory, District,
        // Tier)
        HierarchicalMetadata metadata = ProductMetadataUtil.extractMetadata(folderPath, fileName);

        // ── 1. STATE IMAGE HANDLING & VALIDATION ────────────────────────────────────
        if (metadata.itemType == ProductMetadataUtil.ItemType.STATE_IMAGE) {
            boolean inStateImagesFolder = folderPath != null && folderPath.stream()
                    .anyMatch(ProductMetadataUtil::isStateImagesFolder);
            if (inStateImagesFolder) {
                log.info(
                        "[PIPELINE][STATE_IMAGE][SKIPPED] File '{}' (Drive ID: {}) in path {} is inside State images folder. Skipping product ingestion.",
                        fileName, file.getId(), folderPath);
                filesSkipped.incrementAndGet();
                return;
            }
            log.info("[PIPELINE][STATE_IMAGE] Processing state image '{}' for state '{}'", fileName, metadata.state);
        } else if (metadata.itemType == ProductMetadataUtil.ItemType.NON_RESOURCE) {
            log.info(
                    "[PIPELINE][NON_RESOURCE][SKIPPED] File '{}' (Drive ID: {}) in path {} is not an educational resource. Skipping.",
                    fileName, file.getId(), folderPath);
            filesSkipped.incrementAndGet();
            return;
        } else {
            // ── FAIL-CLOSED PIPELINE VALIDATION FOR EDUCATIONAL RESOURCE ─────────────
            if (!metadata.hasTierFolder || metadata.accessType == ProductMetadataUtil.AccessType.UNKNOWN) {
                log.error(
                        "[PIPELINE][RESOURCE][UNKNOWN][REJECTED] File '{}' (Drive ID: {}): Folder path {} lacks an explicit Free or Paid tier folder.",
                        fileName, file.getId(), folderPath);
                filesFailed.incrementAndGet();
                return;
            }

            if (metadata.accessType == ProductMetadataUtil.AccessType.FREE) {
                log.info("[PIPELINE][RESOURCE][FREE] File '{}' (Drive ID: {}) in path {} classified as FREE.",
                        fileName, file.getId(), folderPath);
            } else if (metadata.accessType == ProductMetadataUtil.AccessType.PAID) {
                log.info("[PIPELINE][RESOURCE][PAID] File '{}' (Drive ID: {}) in path {} classified as PAID.",
                        fileName, file.getId(), folderPath);
            }
        }

        String state = metadata.state;
        String stateSlug = metadata.stateSlug;
        String navbarCategory = metadata.navbarCategory;
        String navbarSlug = metadata.navbarSlug;
        String district = metadata.district;
        String districtSlug = metadata.districtSlug;

        if (isDestinationManagedByAdmin(stateSlug, districtSlug)) {
            log.info("[PIPELINE][ADMIN_LOCK] Skipping Drive ingestion for '{}' into admin-managed destination {}/{}",
                    fileName, stateSlug, districtSlug);
            filesSkipped.incrementAndGet();
            return;
        }
        boolean isFree = (metadata.itemType == ProductMetadataUtil.ItemType.STATE_IMAGE) || metadata.isFree;
        double price = isFree ? 0.0 : 99.0;

        // ── Construct S3 Key ────────────────────────────────────────────────────────
        // State Image structure: states/state-slug/filename.ext
        // Generic structure: state-slug/navbar-slug/filename.pdf
        // District structure: state-slug/category-slug/district-slug/tier/filename.pdf
        String s3Key = (metadata.itemType == ProductMetadataUtil.ItemType.STATE_IMAGE)
                ? "states/" + metadata.stateSlug + "/" + fileName
                : metadata.buildS3Key(fileName);
        long size = file.getSize() != null ? file.getSize() : 0;
        String fileMimeType = targetMimeType != null ? targetMimeType : Product.determineMimeType(fileName);
        String contentType = Product.determineContentType(fileMimeType, fileName);

        log.info("[GENERIC PIPELINE] state={} navbarCategory={} district={} s3Key={}",
                state, navbarCategory, district, s3Key);

        // ── Step 1: Download & Compute Checksum ──────────────────────────────
        byte[] fileBytes;
        String checksum;
        try (InputStream inputStream = isGoogleDoc
                ? googleDriveSyncService.downloadFile(file.getId(), mimeType)
                : googleDriveSyncService.downloadFile(file.getId())) {

            if (inputStream == null) {
                throw new java.io.IOException("Failed to open stream for Google Drive file: " + fileName);
            }
            fileBytes = inputStream.readAllBytes();
            if (size <= 0) {
                size = fileBytes.length;
            }
            checksum = calculateSHA256(fileBytes);
        }

        // ── Step 2: Idempotent & Incremental Sync Check ───────────────────────────
        Product existing = productRepo.findByGoogleDriveFileId(file.getId());
        if (existing == null)
            existing = productRepo.findByS3Key(s3Key).orElse(null);
        if (existing == null && checksum != null) {
            List<Product> checksumMatches = productRepo.findAllByChecksum(checksum);
            if (checksumMatches != null && !checksumMatches.isEmpty()) {
                existing = checksumMatches.stream()
                        .filter(p -> p != null && stateSlug.equalsIgnoreCase(p.getStateSlug()))
                        .findFirst()
                        .orElse(checksumMatches.get(0));
            }
        }

        // Never overwrite or modify Admin Direct Upload / non-Drive authoritative products
        if (existing != null && existing.isAdminManaged()) {
            log.info("[SYNC] Preserving admin-managed product untouched: {}", existing.getTitle());
            filesSkipped.incrementAndGet();
            return;
        }

        // Incremental sync: If checksum matches existing record, skip re-uploading
        if (existing != null && checksum != null && checksum.equals(existing.getChecksum())
                && Boolean.TRUE.equals(existing.getIsLatestVersion())) {
            log.info("[INCREMENTAL SYNC] File unchanged, skipping re-upload: {}", fileName);
            existing.setLastSync(new Date());
            productRepo.save(existing);
            filesSkipped.incrementAndGet();
            return;
        }

        Product product;
        if (existing != null && checksum != null && !checksum.equals(existing.getChecksum())) {
            // Versioning: File modified on Drive → create new version (v2, v3...)
            log.info("[VERSIONING] Modifying file {}, creating version {}", fileName,
                    (existing.getVersion() != null ? existing.getVersion() : 1) + 1);
            existing.setIsLatestVersion(false);
            if (!isProtectedFromUnpublish(existing)) {
                existing.setPublished(false);
            }
            productRepo.save(existing);

            product = new Product();
            product.setVersion((existing.getVersion() != null ? existing.getVersion() : 1) + 1);
            product.setPreviousVersionId(existing.getId());
            product.setIsLatestVersion(true);
            duplicatesFound.incrementAndGet();
        } else if (existing != null) {
            product = existing;
            product.setIsLatestVersion(true);
        } else {
            product = new Product();
            product.setVersion(1);
            product.setIsLatestVersion(true);
            product.setOriginalFileName(fileName);
            product.setFileName(fileName);
            product.setFileExtension(fileExtension);
            product.setImportedFromDrive(true);
            product.setCreatedAt(new Date());
            log.info("[GENERIC PIPELINE] Creating new product record for: {}", fileName);
        }

        // ── Step 3: Populate Smart Metadata ────────────────────────────────────────
        String displayTitle = Product.stripExtension(fileName);
        product.setTitle(displayTitle);
        product.setDisplayTitle(displayTitle);
        product.setType(contentType);
        product.setContentType(contentType);
        product.setMimeType(fileMimeType);
        product.setFileSize(size);
        product.setState(ProductMetadataUtil.normalizeName(state));
        product.setStateSlug(stateSlug);
        product.setDistrict(ProductMetadataUtil.normalizeName(district));
        product.setDistrictSlug(districtSlug);
        product.setNavbarCategory(navbarCategory);
        product.setNavbarSlug(navbarSlug);
        product.setCategorySlug(navbarSlug);
        product.setSubcategory(metadata.subcategory);
        product.setSubcategorySlug(metadata.subcategorySlug);
        product.setSubfolderPath(metadata.subfolderPath);

        List<String> crumbs = new ArrayList<>();
        if (state != null)
            crumbs.add(state);
        if (navbarCategory != null)
            crumbs.add(navbarCategory);
        if (metadata.subcategory != null)
            crumbs.add(metadata.subcategory);
        product.setBreadcrumbs(crumbs);

        product.setGoogleDriveFileId(file.getId());
        product.setGoogleDriveParentId(parentFolderId);
        product.setChecksum(checksum);
        product.setLastSync(new Date());
        product.setSource("Google Drive");
        product.setPublished(true);
        product.setPublishedField(true);
        product.setFree(isFree);
        product.setPrice(price);
        product.setCategory(navbarCategory != null ? navbarCategory : (isFree ? "Free Resources" : "Paid Resources"));
        product.setIngestionStatus(IngestionStatus.PROCESSING);
        product.setUpdatedAt(new Date());

        product = productRepo.save(product);

        // ── Step 4: Atomic S3 Upload ─────────────────────────────────────────
        try (InputStream uploadStream = new java.io.ByteArrayInputStream(fileBytes)) {
            String returnedKey = s3Service.uploadFileWithKey(uploadStream, size, s3Key, fileMimeType);
            String canonicalKey = s3Service.getObjectKey(returnedKey);

            product.setS3Key(canonicalKey);
            product.setStorageKey(canonicalKey);
            product.setS3Url(canonicalKey);
            product.setIngestionStatus(IngestionStatus.COMPLETED);
            product.setUpdatedAt(new Date());
            product = productRepo.save(product);

            log.info("[GENERIC PIPELINE] SUCCESS state={} navbarCategory={} s3Key={}",
                    state, navbarCategory, canonicalKey);

            // ── Step 5: Archive ONLY After S3 + Mongo Success ─────────────────────
            if (archiveFolderId != null && !archiveFolderId.isEmpty() && !archiveFolderId.equals("null")) {
                googleDriveSyncService.moveFileToArchive(file.getId(), parentFolderId, archiveFolderId);
                product.setArchived(true);
                productRepo.save(product);
                log.info("[GENERIC PIPELINE] Archived in Drive: {}", fileName);
            }

            if (existing != null) {
                filesSkipped.incrementAndGet();
            } else {
                filesUploaded.incrementAndGet();
            }
        } catch (Exception e) {
            filesFailed.incrementAndGet();
            product.setIngestionStatus(IngestionStatus.FAILED);
            product.setUpdatedAt(new Date());
            productRepo.save(product);
            log.error("[GENERIC PIPELINE] FAILED file={} error={}", fileName, e.getMessage());
            throw e;
        }
    }

    private String calculateSHA256(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(data);
            StringBuilder hexString = new StringBuilder();
            for (byte b : hash) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1)
                    hexString.append('0');
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (Exception e) {
            return null;
        }
    }
}
