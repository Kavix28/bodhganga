package com.bodhganga.bodhganga.controllers;

import com.bodhganga.bodhganga.entity.Product;
import com.bodhganga.bodhganga.services.AdminResourceService;
import com.bodhganga.bodhganga.services.AdminResourceService.ResourceUploadResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/admin/resources")
@PreAuthorize("hasRole('ADMIN')")
public class AdminResourceController {

    private static final Logger log = LoggerFactory.getLogger(AdminResourceController.class);

    private final AdminResourceService adminResourceService;
    private final com.bodhganga.bodhganga.services.S3Service s3Service;

    public AdminResourceController(AdminResourceService adminResourceService,
                                   com.bodhganga.bodhganga.services.S3Service s3Service) {
        this.adminResourceService = adminResourceService;
        this.s3Service = s3Service;
    }

    @GetMapping("/state/{stateSlug}")
    public ResponseEntity<Map<String, Object>> getStateResources(
            @PathVariable("stateSlug") String stateSlug) {
        return wrapData(() -> adminResourceService.getDistrictResources(stateSlug, "general"));
    }

    /**
     * Admin Endpoint to list all canonical districts and active (published + unpublished) resource counts for a state.
     */
    @GetMapping("/state/{stateSlug}/districts")
    public ResponseEntity<Map<String, Object>> getStateDistricts(
            @PathVariable("stateSlug") String stateSlug) {
        return wrapData(() -> adminResourceService.getStateDistrictCounts(stateSlug));
    }

    /**
     * Admin Endpoint to List All Active (Non-Archived) Resources for a District
     * Returns both published and unpublished resources so admins can manage their
     * publication status.
     */
    @GetMapping("/state/{stateSlug}/district/{districtSlug}")
    public ResponseEntity<Map<String, Object>> getDistrictResources(
            @PathVariable("stateSlug") String stateSlug,
            @PathVariable("districtSlug") String districtSlug,
            @RequestParam(value = "tier", required = false) String tier) {
        return wrapData(() -> adminResourceService.getDistrictResources(stateSlug, districtSlug, tier));
    }

    private ResponseEntity<Map<String, Object>> wrapData(java.util.function.Supplier<?> supplier) {
        Map<String, Object> response = new HashMap<>();
        try {
            response.put("success", true);
            response.put("data", supplier.get());
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            response.put("success", false);
            response.put("error", e.getMessage());
            return ResponseEntity.internalServerError().body(response);
        }
    }

    /**
     * Admin Resource Upload Endpoint
     * Uploads PDF file, validates state & district against canonical master data,
     * calculates SHA-256 hash, enforces free/paid semantics, uploads to S3, and
     * creates Mongo product record.
     */
    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Map<String, Object>> uploadResource(
            @RequestParam("file") MultipartFile file,
            @RequestParam("stateSlug") String stateSlug,
            @RequestParam("districtSlug") String districtSlug,
            @RequestParam(value = "resourceScope", required = false) String resourceScope,
            @RequestParam(value = "isFree", defaultValue = "true") boolean isFree,
            @RequestParam(value = "category", required = false) String category,
            @RequestParam(value = "title", required = false) String title,
            @RequestParam(value = "description", required = false) String description,
            @RequestParam(value = "publish", required = false) Boolean publish,
            @RequestParam(value = "publishNow", required = false) Boolean publishNow,
            @RequestParam(value = "price", required = false) Double price) {
        Map<String, Object> response = new HashMap<>();
        try {
            boolean effectivePublish = publishNow != null ? publishNow : (publish != null ? publish : true);
            ResourceUploadResult result = adminResourceService.uploadResource(
                    file, stateSlug, districtSlug, resourceScope, isFree, category, title, description, effectivePublish, price);

            Product p = result.getProduct();
            Map<String, Object> data = new HashMap<>();
            data.put("id", p.getId());
            data.put("title", p.getTitle());
            data.put("description", p.getDescription());
            data.put("state", p.getState());
            data.put("stateSlug", p.getStateSlug());
            data.put("district", p.getDistrict());
            data.put("districtSlug", p.getDistrictSlug());
            data.put("isFree", p.isFree());
            data.put("price", p.getPrice());
            data.put("category", p.getCategory());
            data.put("categorySlug", p.getCategorySlug());
            data.put("sectionSlug", p.getSectionSlug());
            data.put("resourceScope", p.getResourceScope());
            data.put("contentArea", p.getContentArea());
            String effectiveKey = p.getS3Key() != null ? p.getS3Key() : p.getStorageKey();
            String previewUrl = null;
            if (effectiveKey != null && !effectiveKey.isBlank()) {
                try {
                    previewUrl = s3Service.generatePresignedGetUrl(effectiveKey);
                } catch (Exception e) {
                    log.warn("Could not generate presigned preview URL for key: {}", effectiveKey);
                }
            }
            data.put("s3Key", effectiveKey);
            data.put("s3Url", previewUrl != null ? previewUrl : (p.getS3Url() != null ? p.getS3Url() : effectiveKey));
            data.put("previewUrl", previewUrl);
            data.put("published", p.isPublished());
            data.put("isPublished", p.isPublished());
            data.put("archived", p.isArchived());
            data.put("contentHash", p.getContentHash());
            data.put("fileSize", p.getFileSize());
            data.put("type", p.getType());
            data.put("contentType", p.getContentType());
            data.put("mimeType", p.getMimeType());
            data.put("fileExtension", p.getFileExtension());

            data.put("isDuplicate", result.isDuplicate());
            data.put("isReclassified", result.isReclassified());
            data.put("created", !result.isDuplicate() && !result.isReclassified());
            data.put("previousDestination", result.getPreviousDestination());
            data.put("newDestination", result.getNewDestination());
            data.put("currentDestination", result.getCurrentDestination());

            response.put("success", true);
            response.put("isDuplicate", result.isDuplicate());
            response.put("isReclassified", result.isReclassified());
            response.put("created", !result.isDuplicate() && !result.isReclassified());
            response.put("previousDestination", result.getPreviousDestination());
            response.put("newDestination", result.getNewDestination());
            response.put("currentDestination", result.getCurrentDestination());
            response.put("message", result.getMessage());
            response.put("data", data);
            response.put("resource", data);

            return ResponseEntity.ok(response);

        } catch (IllegalArgumentException e) {
            log.warn("Admin resource upload validation failed: {}", e.getMessage());
            response.put("success", false);
            response.put("error", e.getMessage());
            response.put("message", e.getMessage());
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(response);

        } catch (Exception e) {
            log.error("Admin resource upload encountered error: {}", e.getMessage(), e);
            response.put("success", false);
            response.put("error", e.getMessage() != null ? e.getMessage() : "Internal server error");
            response.put("message", "Failed to upload resource due to backend error");
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(response);
        }
    }

    /**
     * Admin Endpoint to Toggle Publication Status
     */
    @PatchMapping("/{id}/status")
    public ResponseEntity<Map<String, Object>> updateStatus(
            @PathVariable("id") String id,
            @RequestBody Map<String, Boolean> body) {
        Map<String, Object> response = new HashMap<>();
        try {
            boolean publish = false;
            if (body != null) {
                if (body.containsKey("publish")) {
                    publish = Boolean.TRUE.equals(body.get("publish"));
                } else if (body.containsKey("isPublished")) {
                    publish = Boolean.TRUE.equals(body.get("isPublished"));
                } else if (body.containsKey("publishNow")) {
                    publish = Boolean.TRUE.equals(body.get("publishNow"));
                }
            }
            Product updated = adminResourceService.updatePublicationStatus(id, publish);
            response.put("success", true);
            response.put("message", "Publication status updated successfully.");
            response.put("data", Map.of("id", updated.getId(), "published", updated.isPublished(), "isPublished", updated.isPublished()));
            return ResponseEntity.ok(response);
        } catch (IllegalArgumentException e) {
            response.put("success", false);
            response.put("error", e.getMessage());
            return ResponseEntity.badRequest().body(response);
        } catch (Exception e) {
            response.put("success", false);
            response.put("error", e.getMessage());
            return ResponseEntity.internalServerError().body(response);
        }
    }

    /**
     * Admin Endpoint to Soft-Delete / Archive a Resource
     */
    @PatchMapping("/{id}/archive")
    public ResponseEntity<Map<String, Object>> archiveResource(@PathVariable("id") String id) {
        Map<String, Object> response = new HashMap<>();
        try {
            Product archived = adminResourceService.archiveResource(id);
            response.put("success", true);
            response.put("message", "Resource archived successfully.");
            response.put("data", Map.of("id", archived.getId(), "archived", archived.isArchived()));
            return ResponseEntity.ok(response);
        } catch (IllegalArgumentException e) {
            response.put("success", false);
            response.put("error", e.getMessage());
            return ResponseEntity.badRequest().body(response);
        } catch (Exception e) {
            response.put("success", false);
            response.put("error", e.getMessage());
            return ResponseEntity.internalServerError().body(response);
        }
    }

    /**
     * Admin Endpoint to Purge matching resources from MongoDB and unreferenced S3 keys
     */
    @DeleteMapping("/purge")
    public ResponseEntity<Map<String, Object>> purgeResources(
            @RequestParam(value = "scope", defaultValue = "DISTRICT") String scope,
            @RequestParam("stateSlug") String stateSlug,
            @RequestParam(value = "districtSlug", required = false) String districtSlug,
            @RequestParam(value = "tier", defaultValue = "ALL") String tier,
            @RequestParam(value = "category", required = false) String category,
            @RequestParam(value = "deleteFromS3", defaultValue = "true") boolean deleteFromS3) {
        Map<String, Object> response = new HashMap<>();
        try {
            Map<String, Object> data = adminResourceService.purgeResources(
                    scope, stateSlug, districtSlug, tier, category, deleteFromS3);
            response.put("success", true);
            response.put("message", "Resources purged successfully.");
            response.put("data", data);
            return ResponseEntity.ok(response);
        } catch (IllegalArgumentException e) {
            response.put("success", false);
            response.put("error", e.getMessage());
            return ResponseEntity.badRequest().body(response);
        } catch (Exception e) {
            response.put("success", false);
            response.put("error", e.getMessage());
            return ResponseEntity.internalServerError().body(response);
        }
    }

    /**
     * Admin Endpoint to Permanently Delete a Resource from MongoDB (and S3 if unreferenced)
     */
    @DeleteMapping("/{id}")
    public ResponseEntity<Map<String, Object>> deleteResource(
            @PathVariable("id") String id,
            @RequestParam(value = "deleteFromS3", defaultValue = "true") boolean deleteFromS3) {
        Map<String, Object> response = new HashMap<>();
        try {
            Map<String, Object> data = adminResourceService.hardDeleteResource(id, deleteFromS3);
            response.put("success", true);
            response.put("message", "Resource permanently deleted.");
            response.put("data", data);
            return ResponseEntity.ok(response);
        } catch (IllegalArgumentException e) {
            response.put("success", false);
            response.put("error", e.getMessage());
            return ResponseEntity.badRequest().body(response);
        } catch (Exception e) {
            response.put("success", false);
            response.put("error", e.getMessage());
            return ResponseEntity.internalServerError().body(response);
        }
    }
}
