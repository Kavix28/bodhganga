package com.bodhganga.bodhganga.entity;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.util.Date;

@Document(collection = "products")
@CompoundIndexes({
    @CompoundIndex(name = "state_category_idx", def = "{'stateSlug': 1, 'categorySlug': 1, 'isPublished': 1}"),
    @CompoundIndex(name = "state_navbar_idx", def = "{'stateSlug': 1, 'navbarSlug': 1, 'isPublished': 1}"),
    @CompoundIndex(name = "search_idx", def = "{'stateSlug': 1, 'categorySlug': 1, 'tags': 1, 'isPublished': 1}")
})
public class Product {
    @Id
    private String id;

    private String title;
    private String description;
    @Indexed
    private String stateSlug; // To associate with a specific state
    private String type; // "PDF", "AUDIO", "VIDEO"

    private Double price;
    private String previewUrl; // Thumbnail or sample audio
    private String storageKey; // AWS S3 Object Key for secure download

    @Indexed
    private boolean isPublished;
    private Date createdAt;

    // Fields for PDF import from Google Drive
    private String category;
    @Indexed
    private String categorySlug;
    private String courseId;
    private String fileName;
    private Long fileSize;
    private String sectionSlug;
    private String contentArea;
    private String resourceScope;
    private String contentHash;
    @Indexed(unique = true, sparse = true)
    private String s3Key;
    private String driveUrl;

    @Indexed
    private Boolean importedFromDrive;

    // Recursive State/District Ingestion Fields
    private String state;
    private String district;
    private String districtSlug;
    private String mimeType;
    private String contentType;
    private String displayTitle;
    private String originalFileName;
    private String s3Url;
    private String source;

    private boolean isFree;

    // Hardened pipeline fields
    private String fileExtension;

    @Indexed(unique = true, sparse = true)
    private String googleDriveFileId;
    private IngestionStatus ingestionStatus;
    private Date updatedAt;
    private boolean archived;

    // Document Ingestion Refactor Fields
    private String sourceFileId;
    private String fileType;
    private String stateName;
    private String districtName;
    private boolean published;

    // Generic Hierarchical Pipeline Fields
    private String navbarCategory;
    @Indexed
    private String navbarSlug;
    private String subcategory;
    private String subcategorySlug;
    private String subfolderPath;
    private String googleDriveParentId;
    private Date lastSync;
    private String checksum;
    private Integer version = 1;

    // Zero-Leakage & Multiversioning Fields
    @Indexed
    private Boolean isLatestVersion = true;
    private String previousVersionId;
    @Indexed
    private Boolean isDeleted = false;
    private String md5;
    private String etag;
    private Date driveModifiedTime;

    // Smart Metadata & AI Ready Schema Fields
    private java.util.List<String> breadcrumbs;
    private java.util.List<String> tags;
    private java.util.List<String> keywords;
    private String language = "en";
    private String thumbnailUrl;
    private String ocrText;
    private String summary;
    private java.util.List<Double> embeddings;

    public Product() {
        this.createdAt = new Date();
        this.updatedAt = new Date();
        this.isPublished = false;
        this.published = false;
        this.importedFromDrive = false;
        this.isFree = false;
        this.archived = false;
    }

    public boolean isFree() { return isFree; }
    public void setFree(boolean free) { isFree = free; }

    // Getters and Setters
    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getStateSlug() { return stateSlug; }
    public void setStateSlug(String stateSlug) { this.stateSlug = stateSlug; }
    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
    public Double getPrice() { return price; }
    public void setPrice(Double price) { this.price = price; }
    public String getPreviewUrl() { return previewUrl; }
    public void setPreviewUrl(String previewUrl) { this.previewUrl = previewUrl; }
    public String getStorageKey() { return storageKey; }
    public void setStorageKey(String storageKey) { this.storageKey = storageKey; }
    public boolean isPublished() {
        return this.isPublished || this.published;
    }
    public boolean hasSyncedPublishedFlags() {
        return this.isPublished && this.published;
    }
    @com.fasterxml.jackson.annotation.JsonGetter("isPublished")
    public boolean getIsPublishedJson() {
        return isPublished();
    }
    public void setPublished(boolean published) {
        this.isPublished = published;
        this.published = published;
    }
    public Date getCreatedAt() { return createdAt; }
    public void setCreatedAt(Date createdAt) { this.createdAt = createdAt; }

    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }
    public String getCourseId() { return courseId; }
    public void setCourseId(String courseId) { this.courseId = courseId; }
    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }
    public Long getFileSize() { return fileSize; }
    public void setFileSize(Long fileSize) { this.fileSize = fileSize; }
    public String getS3Key() { return s3Key; }
    public void setS3Key(String s3Key) { this.s3Key = s3Key; }
    public String getDriveUrl() { return driveUrl; }
    public void setDriveUrl(String driveUrl) { this.driveUrl = driveUrl; }
    public Boolean getImportedFromDrive() { return importedFromDrive; }
    public void setImportedFromDrive(Boolean importedFromDrive) { this.importedFromDrive = importedFromDrive; }

    public String getState() { return state; }
    public void setState(String state) { this.state = state; }

    public String getDistrict() { return district; }
    public void setDistrict(String district) { this.district = district; }

    public String getDistrictSlug() { return districtSlug; }
    public void setDistrictSlug(String districtSlug) { this.districtSlug = districtSlug; }

    public String getMimeType() { return mimeType; }
    public void setMimeType(String mimeType) { this.mimeType = mimeType; }

    public String getContentType() { return contentType; }
    public void setContentType(String contentType) { this.contentType = contentType; }

    public String getDisplayTitle() { return displayTitle; }
    public void setDisplayTitle(String displayTitle) { this.displayTitle = displayTitle; }

    public String getOriginalFileName() { return originalFileName; }
    public void setOriginalFileName(String originalFileName) { this.originalFileName = originalFileName; }

    public String getS3Url() { return s3Url; }
    public void setS3Url(String s3Url) { this.s3Url = s3Url; }

    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }

    public String getFileExtension() { return fileExtension; }
    public void setFileExtension(String fileExtension) { this.fileExtension = fileExtension; }

    public String getGoogleDriveFileId() { return googleDriveFileId; }
    public void setGoogleDriveFileId(String googleDriveFileId) { this.googleDriveFileId = googleDriveFileId; }

    public IngestionStatus getIngestionStatus() { return ingestionStatus; }
    public void setIngestionStatus(IngestionStatus ingestionStatus) { this.ingestionStatus = ingestionStatus; }

    public Date getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Date updatedAt) { this.updatedAt = updatedAt; }

    public boolean isArchived() { return archived; }
    public void setArchived(boolean archived) { this.archived = archived; }

    public String getSourceFileId() { return sourceFileId; }
    public void setSourceFileId(String sourceFileId) { this.sourceFileId = sourceFileId; }

    public String getFileType() { return fileType; }
    public void setFileType(String fileType) { this.fileType = fileType; }

    public String getStateName() { return stateName; }
    public void setStateName(String stateName) { this.stateName = stateName; }

    public String getDistrictName() { return districtName; }
    public void setDistrictName(String districtName) { this.districtName = districtName; }

    public boolean getPublished() { return published; }
    public void setPublishedField(boolean published) {
        this.published = published;
        this.isPublished = published;
    }

    public static String getFileExtension(String fileName) {
        if (fileName == null) return "";
        int lastDot = fileName.lastIndexOf('.');
        if (lastDot > 0) {
            return fileName.substring(lastDot + 1).toLowerCase();
        }
        return "";
    }

    public static String generateSlug(String name) {
        if (name == null || name.isBlank()) return "general";
        String normalized = java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "");
        return normalized.toLowerCase()
                .trim()
                .replaceAll("[^a-z0-9\\s-]", "")
                .replaceAll("\\s+", "-")
                .replaceAll("-+", "-");
    }

    public static String stripExtension(String fileName) {
        if (fileName == null) return "";
        int lastDot = fileName.lastIndexOf('.');
        if (lastDot > 0) {
            String ext = fileName.substring(lastDot + 1).toLowerCase();
            if (java.util.List.of("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "png", "jpg", "jpeg", "webp", "mp3", "m4a", "wav", "ogg", "aac", "flac", "zip", "txt", "mp4", "avi", "mkv", "mov").contains(ext)) {
                return fileName.substring(0, lastDot);
            }
        }
        return fileName;
    }

    public Boolean getIsLatestVersion() { return isLatestVersion; }
    public void setIsLatestVersion(Boolean isLatestVersion) { this.isLatestVersion = isLatestVersion; }

    public String getPreviousVersionId() { return previousVersionId; }
    public void setPreviousVersionId(String previousVersionId) { this.previousVersionId = previousVersionId; }

    public Boolean getIsDeleted() { return isDeleted; }
    public void setIsDeleted(Boolean isDeleted) { this.isDeleted = isDeleted; }

    public String getMd5() { return md5; }
    public void setMd5(String md5) { this.md5 = md5; }

    public String getEtag() { return etag; }
    public void setEtag(String etag) { this.etag = etag; }

    public Date getDriveModifiedTime() { return driveModifiedTime; }
    public void setDriveModifiedTime(Date driveModifiedTime) { this.driveModifiedTime = driveModifiedTime; }

    public java.util.List<String> getBreadcrumbs() { return breadcrumbs; }
    public void setBreadcrumbs(java.util.List<String> breadcrumbs) { this.breadcrumbs = breadcrumbs; }

    public java.util.List<String> getTags() { return tags; }
    public void setTags(java.util.List<String> tags) { this.tags = tags; }

    public java.util.List<String> getKeywords() { return keywords; }
    public void setKeywords(java.util.List<String> keywords) { this.keywords = keywords; }

    public String getLanguage() { return language; }
    public void setLanguage(String language) { this.language = language; }

    public String getThumbnailUrl() { return thumbnailUrl; }
    public void setThumbnailUrl(String thumbnailUrl) { this.thumbnailUrl = thumbnailUrl; }

    public String getOcrText() { return ocrText; }
    public void setOcrText(String ocrText) { this.ocrText = ocrText; }

    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }

    public java.util.List<Double> getEmbeddings() { return embeddings; }
    public void setEmbeddings(java.util.List<Double> embeddings) { this.embeddings = embeddings; }

    public String getCategorySlug() { return categorySlug; }
    public void setCategorySlug(String categorySlug) { this.categorySlug = categorySlug; }

    public String getSubcategory() { return subcategory; }
    public void setSubcategory(String subcategory) { this.subcategory = subcategory; }

    public String getSubcategorySlug() { return subcategorySlug; }
    public void setSubcategorySlug(String subcategorySlug) { this.subcategorySlug = subcategorySlug; }

    public String getSubfolderPath() { return subfolderPath; }
    public void setSubfolderPath(String subfolderPath) { this.subfolderPath = subfolderPath; }

    public String getNavbarCategory() { return navbarCategory; }
    public void setNavbarCategory(String navbarCategory) { this.navbarCategory = navbarCategory; }

    public String getNavbarSlug() { return navbarSlug; }
    public void setNavbarSlug(String navbarSlug) { this.navbarSlug = navbarSlug; }

    public String getGoogleDriveParentId() { return googleDriveParentId; }
    public void setGoogleDriveParentId(String googleDriveParentId) { this.googleDriveParentId = googleDriveParentId; }

    public Date getLastSync() { return lastSync; }
    public void setLastSync(Date lastSync) { this.lastSync = lastSync; }

    public String getChecksum() { return checksum; }
    public void setChecksum(String checksum) { this.checksum = checksum; }

    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }

    public static String determineContentType(String mimeType, String fileName) {
        if (mimeType != null) {
            String mt = mimeType.toLowerCase();
            if (mt.equals("application/pdf")) return "PDF";
            if (mt.equals("application/msword") || mt.equals("application/vnd.openxmlformats-officedocument.wordprocessingml.document")) return "DOCUMENT";
            if (mt.equals("application/vnd.ms-excel") || mt.equals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")) return "SPREADSHEET";
            if (mt.equals("application/vnd.ms-powerpoint") || mt.equals("application/vnd.openxmlformats-officedocument.presentationml.presentation")) return "PRESENTATION";
            if (mt.equals("image/webp")) return "IMAGE";
            if (mt.equals("application/zip") || mt.equals("application/x-zip-compressed")) return "ZIP";
            if (mt.equals("text/plain")) return "TEXT";
            if (mt.startsWith("image/")) return "IMAGE";
            if (mt.startsWith("audio/")) return "AUDIO";
            if (mt.startsWith("video/")) return "VIDEO";
        }
        if (fileName != null) {
            int lastDot = fileName.lastIndexOf('.');
            if (lastDot > 0) {
                String ext = fileName.substring(lastDot + 1).toLowerCase();
                switch (ext) {
                    case "pdf": return "PDF";
                    case "doc": case "docx": return "DOCUMENT";
                    case "xls": case "xlsx": return "SPREADSHEET";
                    case "ppt": case "pptx": return "PRESENTATION";
                    case "png": case "jpg": case "jpeg": case "webp": return "IMAGE";
                    case "mp3": case "m4a": case "wav": case "ogg": case "aac": case "flac": return "AUDIO";
                    case "zip": return "ZIP";
                    case "txt": return "TEXT";
                    case "mp4": case "avi": case "mkv": case "mov": return "VIDEO";
                }
            }
        }
        return "DOCUMENT";
    }

    public static String determineMimeType(String fileName) {
        if (fileName != null) {
            int lastDot = fileName.lastIndexOf('.');
            if (lastDot > 0) {
                String ext = fileName.substring(lastDot + 1).toLowerCase();
                switch (ext) {
                    case "pdf": return "application/pdf";
                    case "doc": return "application/msword";
                    case "docx": return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
                    case "xls": return "application/vnd.ms-excel";
                    case "xlsx": return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
                    case "ppt": return "application/vnd.ms-powerpoint";
                    case "pptx": return "application/vnd.openxmlformats-officedocument.presentationml.presentation";
                    case "png": return "image/png";
                    case "jpg": case "jpeg": return "image/jpeg";
                    case "webp": return "image/webp";
                    case "mp3": return "audio/mpeg";
                    case "m4a": return "audio/x-m4a";
                    case "wav": return "audio/wav";
                    case "ogg": return "audio/ogg";
                    case "aac": return "audio/aac";
                    case "flac": return "audio/flac";
                    case "zip": return "application/zip";
                    case "txt": return "text/plain";
                    case "avi": return "video/x-msvideo";
                    case "mkv": return "video/x-matroska";
                    case "mov": return "video/quicktime";
                    case "mp4": return "video/mp4";
                }
            }
        }
        return "application/octet-stream";
    }
    public String getSectionSlug() {
    return sectionSlug;
}

public void setSectionSlug(String sectionSlug) {
    this.sectionSlug = sectionSlug;
}

public String getContentArea() {
    return contentArea;
}

public void setContentArea(String contentArea) {
    this.contentArea = contentArea;
}

public String getContentHash() {
    return contentHash;
}

public void setContentHash(String contentHash) {
    this.contentHash = contentHash;
}

    public static final String SCOPE_STATE = "STATE";
    public static final String SCOPE_DISTRICT = "DISTRICT";

    public static final String CATEGORY_HISTORY = "History";
    public static final String CATEGORY_GEOGRAPHY = "Geography";
    public static final String CATEGORY_ART_CULTURE = "Art & Culture";
    public static final String CATEGORY_HERITAGE_SITES = "Heritage & Sites";

    public static final String SLUG_HISTORY = "history";
    public static final String SLUG_GEOGRAPHY = "geography";
    public static final String SLUG_ART_CULTURE = "art-culture";
    public static final String SLUG_HERITAGE_SITES = "heritage-sites";

    public static String resolveCanonicalCategory(String input) {
        if (input == null || input.isBlank()) return null;
        String clean = input.trim().toLowerCase();
        if (clean.equals("history")) {
            return CATEGORY_HISTORY;
        }
        if (clean.equals("geography") || clean.equals("geo")) {
            return CATEGORY_GEOGRAPHY;
        }
        if (clean.equals("art-culture") || clean.equals("art-and-culture")
                || clean.equals("art & culture") || clean.equals("art and culture")
                || clean.equals("art_culture") || clean.equals("art_and_culture")
                || clean.equals("art") || clean.equals("culture")
                || clean.equals("arts-culture") || clean.equals("arts & culture")
                || clean.equals("arts and culture")) {
            return CATEGORY_ART_CULTURE;
        }
        if (clean.equals("heritage-sites") || clean.equals("heritage-monuments")
                || clean.equals("heritage-sites-monuments") || clean.equals("monuments")
                || clean.equals("heritage & sites") || clean.equals("heritage and sites")
                || clean.equals("heritage_sites") || clean.equals("heritage_monuments")
                || clean.equals("heritage")
                || clean.equals("history, heritage & sites") || clean.equals("history, heritage and sites")
                || clean.equals("history-heritage-sites") || clean.equals("history_heritage_sites")
                || clean.equals("history heritage & sites") || clean.equals("history heritage and sites")
                || clean.equals("heritage sites") || clean.equals("sites")) {
            return CATEGORY_HERITAGE_SITES;
        }
        return null;
    }

    public static String resolveCanonicalCategorySlug(String input) {
        if (input == null || input.isBlank()) return null;
        String clean = input.trim().toLowerCase();
        if (clean.equals("history")) {
            return SLUG_HISTORY;
        }
        if (clean.equals("geography") || clean.equals("geo")) {
            return SLUG_GEOGRAPHY;
        }
        if (clean.equals("art-culture") || clean.equals("art-and-culture")
                || clean.equals("art & culture") || clean.equals("art and culture")
                || clean.equals("art_culture") || clean.equals("art_and_culture")
                || clean.equals("art") || clean.equals("culture")
                || clean.equals("arts-culture") || clean.equals("arts & culture")
                || clean.equals("arts and culture")) {
            return SLUG_ART_CULTURE;
        }
        if (clean.equals("heritage-sites") || clean.equals("heritage-monuments")
                || clean.equals("heritage-sites-monuments") || clean.equals("monuments")
                || clean.equals("heritage & sites") || clean.equals("heritage and sites")
                || clean.equals("heritage_sites") || clean.equals("heritage_monuments")
                || clean.equals("heritage")
                || clean.equals("history, heritage & sites") || clean.equals("history, heritage and sites")
                || clean.equals("history-heritage-sites") || clean.equals("history_heritage_sites")
                || clean.equals("history heritage & sites") || clean.equals("history heritage and sites")
                || clean.equals("heritage sites") || clean.equals("sites")) {
            return SLUG_HERITAGE_SITES;
        }
        return null;
    }

    public static boolean isCanonicalStateCategory(String input) {
        return resolveCanonicalCategory(input) != null;
    }

    public static boolean isStrictCanonicalCategory(String input) {
        if (input == null || input.isBlank()) return false;
        String trimmed = input.trim();
        return trimmed.equals(CATEGORY_HISTORY)
                || trimmed.equals(CATEGORY_GEOGRAPHY)
                || trimmed.equals(CATEGORY_ART_CULTURE)
                || trimmed.equals(CATEGORY_HERITAGE_SITES);
    }

    public static boolean isStrictCanonicalSlug(String input) {
        if (input == null || input.isBlank()) return false;
        String clean = input.trim().toLowerCase();
        return clean.equals(SLUG_HISTORY)
                || clean.equals(SLUG_GEOGRAPHY)
                || clean.equals(SLUG_ART_CULTURE)
                || clean.equals(SLUG_HERITAGE_SITES);
    }

    public static Boolean inferTierIsFreeFromS3Key(String key) {
        if (key == null || key.isBlank()) return null;
        String lower = key.replace('\\', '/').toLowerCase();
        if (lower.contains("/free/") || lower.startsWith("free/")) return Boolean.TRUE;
        if (lower.contains("/paid/") || lower.startsWith("paid/")) return Boolean.FALSE;
        return null;
    }

    public boolean matchesStrictTier(boolean wantFree) {
        String key = (s3Key != null && !s3Key.isBlank()) ? s3Key : storageKey;
        Boolean keyTier = inferTierIsFreeFromS3Key(key);
        if (keyTier != null && keyTier.booleanValue() != wantFree) {
            return false;
        }
        if (wantFree) {
            return this.isFree
                    && "free".equalsIgnoreCase(this.categorySlug)
                    && (this.price == null || this.price == 0.0);
        }
        return !this.isFree
                && "paid".equalsIgnoreCase(this.categorySlug)
                && this.price != null && this.price > 0.0;
    }

    public boolean hasConsistentKeyAndTier() {
        String key = (s3Key != null && !s3Key.isBlank()) ? s3Key : storageKey;
        Boolean keyTier = inferTierIsFreeFromS3Key(key);
        return keyTier == null || keyTier.booleanValue() == this.isFree;
    }

    public boolean isAdminManaged() {
        if ("Admin Direct Upload".equalsIgnoreCase(this.source)) {
            return true;
        }
        return Boolean.FALSE.equals(this.importedFromDrive)
                && (this.googleDriveFileId == null || this.googleDriveFileId.isBlank())
                && (this.contentHash != null || this.resourceScope != null
                        || (this.s3Key != null && this.s3Key.startsWith("states/")));
    }

    public String getRawResourceScope() {
        return this.resourceScope;
    }

    public String getResourceScope() {
        if (resourceScope != null && !resourceScope.isBlank()) {
            return resourceScope.trim().toUpperCase();
        }
        if ("STATE_CONTENT".equalsIgnoreCase(contentArea)) {
            return SCOPE_STATE;
        }
        if ("general".equalsIgnoreCase(districtSlug) && (isCanonicalStateCategory(category) || isCanonicalStateCategory(categorySlug))) {
            return SCOPE_STATE;
        }
        if (districtSlug != null && !districtSlug.isBlank() && !"general".equalsIgnoreCase(districtSlug)) {
            return SCOPE_DISTRICT;
        }
        return null;
    }

    public void setResourceScope(String resourceScope) {
        this.resourceScope = resourceScope;
    }

    public boolean isStateScope() {
        if (stateSlug == null || stateSlug.isBlank()) {
            return false;
        }
        if (districtSlug == null || districtSlug.isBlank()) {
            if (SCOPE_STATE.equalsIgnoreCase(resourceScope) || "STATE_CONTENT".equalsIgnoreCase(contentArea)) {
                return isCanonicalStateCategory(category)
                        || isCanonicalStateCategory(categorySlug)
                        || isCanonicalStateCategory(sectionSlug);
            }
            return false;
        }
        String cleanDSlug = districtSlug.trim().toLowerCase();
        if (!cleanDSlug.equals("general") && !cleanDSlug.equals("state")) {
            return false;
        }
        // State resources must strictly belong to one of the canonical state categories
        return isCanonicalStateCategory(category)
                || isCanonicalStateCategory(categorySlug)
                || isCanonicalStateCategory(sectionSlug);
    }

    public boolean matchesCategory(String requestedCategoryOrSlug) {
        String canonicalTarget = resolveCanonicalCategory(requestedCategoryOrSlug);
        if (canonicalTarget == null) {
            return false;
        }
        String prodCat = resolveCanonicalCategory(this.category);
        String prodCatSlug = resolveCanonicalCategory(this.categorySlug);
        String prodSecSlug = resolveCanonicalCategory(this.sectionSlug);

        return canonicalTarget.equals(prodCat)
                || canonicalTarget.equals(prodCatSlug)
                || canonicalTarget.equals(prodSecSlug);
    }
}
