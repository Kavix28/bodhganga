package com.bodhganga.bodhganga.controllers;

import com.bodhganga.bodhganga.dto.ApiResponseDTO;
import com.bodhganga.bodhganga.entity.State;
import com.bodhganga.bodhganga.entity.Product;
import com.bodhganga.bodhganga.repo.StateRepo;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationResults;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.bodhganga.bodhganga.service.QuizAvailabilityService;

@RestController
@RequestMapping("/api/states")
@CrossOrigin(origins = { "http://localhost:5173", "http://localhost:3000" })
public class StateController {

    private final StateRepo stateRepo;
    private final MongoTemplate mongoTemplate;
    private final QuizAvailabilityService quizAvailabilityService;

    public StateController(StateRepo stateRepo, MongoTemplate mongoTemplate,
            QuizAvailabilityService quizAvailabilityService) {
        this.stateRepo = stateRepo;
        this.mongoTemplate = mongoTemplate;
        this.quizAvailabilityService = quizAvailabilityService;
    }


    
    public record CategoryInfo(String navbarCategory, String navbarSlug, long notesCount) {}

    public record DistrictInfo(
            String district,
            String districtSlug,
            long count,
            long free,
            long paid,
            long total,
            Boolean quizAvailable) {
        public DistrictInfo(String district, String districtSlug, long count) {
            this(district, districtSlug, count, 0L, count, count, false);
        }

        public DistrictInfo(String district, String districtSlug, long count, Boolean quizAvailable) {
            this(district, districtSlug, count, 0L, count, count, quizAvailable);
        }

        public DistrictInfo(String district, String districtSlug, long count, long free, long paid, Boolean quizAvailable) {
            this(district, districtSlug, count, free, paid, count > 0 ? count : (free + paid), quizAvailable);
        }

        public boolean isQuizAvailable() {
            return Boolean.TRUE.equals(quizAvailable);
        }

        public long getPdfCount() {
            return total;
        }
    }


    /**
     * GET /api/states/available
     * Returns all states that have at least one published product.
     *
     * CRITICAL FIX: No longer requires a State document to exist in the states
     * collection.
     * Derived directly from the products aggregation so any ingested state always
     * appears.
     */
    /**
     * GET /api/states/available
     * Returns all canonical states from the states collection, enriched with
     * product resource counts.
     * Guarantees that states exist independently of product counts and never vanish
     * if products are 0.
     */
    @GetMapping("/available")
    public ResponseEntity<List<java.util.Map<String, Object>>> getAvailableStates() {
        // 1. Get published, non-archived product counts per state slug
        Aggregation agg = Aggregation.newAggregation(
                Aggregation.match(new Criteria().andOperator(
                        Criteria.where("archived").ne(true),
                        Criteria.where("isDeleted").ne(true),
                        Criteria.where("stateSlug").exists(true).ne(null).ne("").ne("general"),
                        new Criteria().orOperator(
                                Criteria.where("isPublished").is(true),
                                Criteria.where("published").is(true)
                        )
                )),
                Aggregation.group("stateSlug")
                        .first("state").as("name")
                        .count().as("notesCount")
                        .addToSet("districtSlug").as("districtSlugs"),
                Aggregation.project("name", "notesCount", "districtSlugs")
                        .and("_id").as("id")
                        .andExclude("_id"));

        AggregationResults<org.bson.Document> results = mongoTemplate.aggregate(agg, "products",
                org.bson.Document.class);

        java.util.Map<String, Long> productCountsBySlug = new java.util.HashMap<>();
        java.util.Map<String, String> stateNamesBySlug = new java.util.HashMap<>();
        java.util.Map<String, Set<String>> productDistrictsBySlug = new java.util.HashMap<>();

        for (org.bson.Document doc : results.getMappedResults()) {
            String rawSlug = doc.getString("id");
            String name = doc.getString("name");
            Number countNum = (Number) doc.get("notesCount");
            long count = countNum != null ? countNum.longValue() : 0L;
            if (rawSlug != null && !rawSlug.isBlank()) {
                String slug = Product.generateSlug(rawSlug);
                productCountsBySlug.merge(slug, count, Long::sum);
                if (name != null && !name.isBlank()) {
                    stateNamesBySlug.putIfAbsent(slug, name);
                }
                Object rawDistrictsObj = doc.get("districtSlugs");
                if (rawDistrictsObj instanceof java.util.Collection<?> rawDistricts) {
                    Set<String> distSet = productDistrictsBySlug.computeIfAbsent(slug, k -> new java.util.HashSet<>());
                    for (Object dObj : rawDistricts) {
                        if (dObj == null) continue;
                        String dStr = String.valueOf(dObj);
                        if (dStr.isBlank()) continue;
                        String dSlug = canonicalDistrictSlug(dStr);
                        if (!"general".equalsIgnoreCase(dSlug)
                                && !"state".equalsIgnoreCase(dSlug)
                                && !"state-images".equalsIgnoreCase(dSlug)
                                && !"images".equalsIgnoreCase(dSlug)
                                && !"stateimages".equalsIgnoreCase(dSlug)) {
                            distSet.add(dSlug);
                        }
                    }
                }
            }
        }

        // 2. Fetch canonical states master data
        List<State> canonicalStates = stateRepo.findAll();
        java.util.Map<String, java.util.Map<String, Object>> resultMap = new java.util.LinkedHashMap<>();
        Set<String> quizAvailableStates = quizAvailabilityService.getAvailableStateSlugs();

        // Populate canonical states first
        for (State s : canonicalStates) {
            String slug = Product.generateSlug(s.getName());
            if (s.getId() != null && !s.getId().isBlank()) {
                slug = Product.generateSlug(s.getId());
            }
            long count = productCountsBySlug.getOrDefault(slug, 0L);
            Set<String> stateDistrictSlugs = new java.util.HashSet<>();
            if (s.getDistricts() != null) {
                for (String d : s.getDistricts()) {
                    if (d != null && !d.isBlank()) {
                        stateDistrictSlugs.add(canonicalDistrictSlug(d));
                    }
                }
            }
            stateDistrictSlugs.addAll(productDistrictsBySlug.getOrDefault(slug, java.util.Collections.emptySet()));

            java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("id", slug);
            m.put("stateSlug", slug);
            m.put("name", s.getName());
            m.put("notesCount", count);
            m.put("districtCount", stateDistrictSlugs.size());
            m.put("isAvailable", count > 0);
            m.put("quizAvailable", quizAvailableStates.contains(slug));
            resultMap.put(slug, m);
        }

        // Add any remaining product-derived states not covered in canonical states
        for (java.util.Map.Entry<String, Long> entry : productCountsBySlug.entrySet()) {
            String slug = entry.getKey();
            if (!resultMap.containsKey(slug)) {
                String displayName = stateNamesBySlug.getOrDefault(slug, slug);
                int districtCount = productDistrictsBySlug.getOrDefault(slug, java.util.Collections.emptySet()).size();
                java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
                m.put("id", slug);
                m.put("stateSlug", slug);
                m.put("name", displayName);
                m.put("notesCount", entry.getValue());
                m.put("districtCount", districtCount);
                m.put("isAvailable", entry.getValue() > 0);
                m.put("quizAvailable", quizAvailableStates.contains(slug));
                resultMap.put(slug, m);
            }
        }

        List<java.util.Map<String, Object>> finalStates = new java.util.ArrayList<>(resultMap.values());
        return ResponseEntity.ok(finalStates);
    }

    /**
     * GET /api/states/{stateSlug}/categories
     * Returns dynamic list of categories available for a given state derived from products
     */
    @GetMapping("/{stateSlug}/categories")
    public ResponseEntity<List<CategoryInfo>> getAvailableCategories(@PathVariable String stateSlug) {
        String cleanSlug = Product.generateSlug(stateSlug);
        Aggregation agg = Aggregation.newAggregation(
            Aggregation.match(new Criteria().andOperator(
                Criteria.where("stateSlug").is(cleanSlug),
                Criteria.where("archived").ne(true),
                Criteria.where("isDeleted").ne(true),
                new Criteria().orOperator(
                    Criteria.where("isPublished").is(true),
                    Criteria.where("published").is(true)
                )
            )),
            Aggregation.project()
                .and(org.springframework.data.mongodb.core.aggregation.ConditionalOperators.ifNull("navbarCategory").thenValueOf("category")).as("effCategory")
                .and(org.springframework.data.mongodb.core.aggregation.ConditionalOperators.ifNull("navbarSlug").thenValueOf("category")).as("effSlug"),
            Aggregation.group("effCategory", "effSlug").count().as("notesCount"),
            Aggregation.project("notesCount")
                .and("_id.effCategory").as("navbarCategory")
                .and("_id.effSlug").as("navbarSlug")
                .andExclude("_id")
        );

        AggregationResults<CategoryInfo> results = mongoTemplate.aggregate(agg, "products", CategoryInfo.class);
        List<CategoryInfo> list = results.getMappedResults();
        return ResponseEntity.ok(list);
    }

    /**
     * GET /api/states/{stateSlug}/category/{categorySlug}
     * Returns published products matching stateSlug + categorySlug
     */
    @GetMapping("/{stateSlug}/category/{categorySlug}")
    public ResponseEntity<List<Product>> getProductsByStateAndCategory(
            @PathVariable String stateSlug,
            @PathVariable String categorySlug) {
        String cleanStateSlug = Product.generateSlug(stateSlug);
        String canonicalCategory = Product.resolveCanonicalCategory(categorySlug);
        org.springframework.data.mongodb.core.query.Query query = new org.springframework.data.mongodb.core.query.Query();
        query.addCriteria(new Criteria().andOperator(
                Criteria.where("stateSlug").is(cleanStateSlug),
                Criteria.where("archived").ne(true),
                Criteria.where("isDeleted").ne(true),
                new Criteria().orOperator(
                        Criteria.where("isPublished").is(true),
                        Criteria.where("published").is(true)
                ),
                new Criteria().orOperator(
                        Criteria.where("navbarSlug").is(categorySlug),
                        Criteria.where("categorySlug").is(categorySlug),
                        Criteria.where("category").is(categorySlug),
                        Criteria.where("category").is(canonicalCategory != null ? canonicalCategory : categorySlug)
                )
        ));

        List<Product> products = mongoTemplate.find(query, Product.class);
        return ResponseEntity.ok(products);
    }

    /**
     * GET /api/states/{stateSlug}/category/{categorySlug}/{id}
     * Returns product by ID
     */
    @GetMapping("/{stateSlug}/category/{categorySlug}/{id}")
    public ResponseEntity<ApiResponseDTO> getCategoryProductById(
            @PathVariable String stateSlug,
            @PathVariable String categorySlug,
            @PathVariable String id) {
        Product product = mongoTemplate.findById(id, Product.class);
        if (product == null || !product.isPublished()) {
            return ResponseEntity.status(404).body(ApiResponseDTO.builder()
                    .success(false)
                    .message("Product not found")
                    .build());
        }

        return ResponseEntity.ok(ApiResponseDTO.builder()
                .success(true)
                .message("Product retrieved")
                .data(product)
                .build());
    }

    /**
     * GET /api/states/{stateSlug}/districts
     * Get districts of a state from canonical master data, enriched with published
     * product counts.
     */
    public static String canonicalDistrictSlug(String raw) {
        if (raw == null || raw.isBlank()) return "general";
        String s = Product.generateSlug(raw);
        if ("chamoukedim".equals(s) || "chmoukedim".equals(s) || "chumoukedim".equals(s) || "chumoukedima".equals(s)
                || s.contains("moukedim")) {
            return "chumoukedima";
        }
        if ("tseminya".equals(s) || "tseminy".equals(s) || "tseminyu".equals(s)
                || s.startsWith("tseminy")) {
            return "tseminyu";
        }
        if ("zunheboto".equals(s)) {
            return "zunheboto";
        }
        return s;
    }

    public static String canonicalDistrictName(String rawName, String slug) {
        if (rawName == null || rawName.isBlank()) {
            return slug != null ? slug : "";
        }
        String s = Product.generateSlug(rawName);
        if ("chamoukedim".equals(s) || "chmoukedim".equals(s) || "chumoukedim".equals(s) || "chumoukedima".equals(s)
                || s.contains("moukedim") || rawName.contains("ChÃ¼moukedim") || rawName.contains("Chümoukedim")) {
            return "Chümoukedima";
        }
        if ("tseminya".equals(s) || "tseminy".equals(s) || "tseminyu".equals(s)
                || s.startsWith("tseminy") || rawName.contains("TseminyÃ¼") || rawName.contains("Tseminyü")) {
            return "Tseminyü";
        }
        if ("zunheboto".equals(s) || rawName.equalsIgnoreCase("Zunheboto") || rawName.equalsIgnoreCase("Zünheboto")) {
            return "Zünheboto";
        }
        return rawName.trim();
    }

    /**
     * GET /api/states/{stateSlug}/districts
     * Get districts of a state from canonical master data, enriched with published
     * product counts (free, paid, total).
     */
    @GetMapping("/{stateSlug}/districts")
    public ResponseEntity<List<DistrictInfo>> getAvailableDistricts(@PathVariable String stateSlug) {
        String cleanStateSlug = Product.generateSlug(stateSlug);

        // Check canonical state in stateRepo first so we can match state name case-insensitively too
        State canonicalState = stateRepo.findById(cleanStateSlug).orElse(null);
        if (canonicalState == null) {
            for (State s : stateRepo.findAll()) {
                if ((s.getId() != null && Product.generateSlug(s.getId()).equals(cleanStateSlug))
                        || Product.generateSlug(s.getName()).equals(cleanStateSlug)) {
                    canonicalState = s;
                    break;
                }
            }
        }

        java.util.regex.Pattern stateSlugPattern = java.util.regex.Pattern.compile(
                "^" + java.util.regex.Pattern.quote(cleanStateSlug) + "$",
                java.util.regex.Pattern.CASE_INSENSITIVE);
        Criteria stateCriteria = Criteria.where("stateSlug").regex(stateSlugPattern);
        if (canonicalState != null && canonicalState.getName() != null && !canonicalState.getName().isBlank()) {
            java.util.regex.Pattern stateNamePattern = java.util.regex.Pattern.compile(
                    "^" + java.util.regex.Pattern.quote(canonicalState.getName().trim()) + "$",
                    java.util.regex.Pattern.CASE_INSENSITIVE);
            stateCriteria = new Criteria().orOperator(
                    Criteria.where("stateSlug").regex(stateSlugPattern),
                    new Criteria().andOperator(
                            new Criteria().orOperator(
                                    Criteria.where("stateSlug").exists(false),
                                    Criteria.where("stateSlug").is(null),
                                    Criteria.where("stateSlug").is(""),
                                    Criteria.where("stateSlug").is("general")
                            ),
                            Criteria.where("state").regex(stateNamePattern)
                    )
            );
        }

        // Fetch published district-level products for this state only
        Query query = new Query();
        query.addCriteria(new Criteria().andOperator(
                stateCriteria,
                Criteria.where("districtSlug").nin("general", "state-images", "images", "stateimages", "state", null, ""),
                Criteria.where("archived").ne(true),
                Criteria.where("isDeleted").ne(true),
                new Criteria().orOperator(
                        Criteria.where("isPublished").is(true),
                        Criteria.where("published").is(true)
                ),
                Criteria.where("resourceScope").ne("STATE")
        ));

        List<Product> districtProducts = mongoTemplate.find(query, Product.class);

        java.util.Map<String, long[]> productCountsMap = new java.util.LinkedHashMap<>(); // slug -> [total, free, paid]
        java.util.Map<String, String> productNamesMap = new java.util.LinkedHashMap<>(); // slug -> display name

        for (Product p : districtProducts) {
            if (p == null || p.isStateScope() || Product.SCOPE_STATE.equalsIgnoreCase(p.getResourceScope())) continue;
            // District counts must strictly exclude state category materials (History, Geography, Art & Culture, Heritage & Sites)
            if (Product.isCanonicalStateCategory(p.getCategory())
                    || Product.isCanonicalStateCategory(p.getCategorySlug())
                    || Product.isCanonicalStateCategory(p.getSectionSlug())) {
                continue;
            }
            String rawDSlug = p.getDistrictSlug();
            if (rawDSlug == null || rawDSlug.isBlank()) continue;
            String cSlug = canonicalDistrictSlug(rawDSlug);
            if ("general".equalsIgnoreCase(cSlug) || "state".equalsIgnoreCase(cSlug)) continue;

            String rawDName = p.getDistrict();
            String cName = canonicalDistrictName(rawDName, cSlug);
            productNamesMap.putIfAbsent(cSlug, cName);

            boolean isFree = p.isFree() || p.getPrice() == null || p.getPrice() == 0.0
                    || "free".equalsIgnoreCase(p.getCategory())
                    || "free".equalsIgnoreCase(p.getCategorySlug());
            long[] counts = productCountsMap.computeIfAbsent(cSlug, k -> new long[3]); // [total, free, paid]
            counts[0]++; // total
            if (isFree) {
                counts[1]++; // free
            } else {
                counts[2]++; // paid
            }
        }

        java.util.Map<String, DistrictInfo> resultMap = new java.util.LinkedHashMap<>();

        if (canonicalState != null && canonicalState.getDistricts() != null) {
            for (String rawDName : canonicalState.getDistricts()) {
                String cSlug = canonicalDistrictSlug(rawDName);
                String cName = canonicalDistrictName(rawDName, cSlug);
                long[] counts = productCountsMap.getOrDefault(cSlug, new long[]{0L, 0L, 0L});
                boolean quizAvail = quizAvailabilityService.isDistrictAvailable(cleanStateSlug, cSlug);
                resultMap.put(cSlug, new DistrictInfo(cName, cSlug, counts[0], counts[1], counts[2], quizAvail));
            }
        }

        // Add any additional product-derived districts
        for (java.util.Map.Entry<String, long[]> entry : productCountsMap.entrySet()) {
            String cSlug = entry.getKey();
            if (!resultMap.containsKey(cSlug)) {
                String cName = productNamesMap.getOrDefault(cSlug, cSlug);
                long[] counts = entry.getValue();
                boolean quizAvail = quizAvailabilityService.isDistrictAvailable(cleanStateSlug, cSlug);
                resultMap.put(cSlug, new DistrictInfo(cName, cSlug, counts[0], counts[1], counts[2], quizAvail));
            }
        }

        return ResponseEntity.ok(new java.util.ArrayList<>(resultMap.values()));
    }

    /**
     * GET /api/states
     * Get all states and UTs
     */
    @GetMapping
    public ResponseEntity<ApiResponseDTO> getAllStates() {
        List<State> states = stateRepo.findAll();
        return ResponseEntity.ok(ApiResponseDTO.builder()
                .success(true)
                .message("States retrieved successfully")
                .data(states)
                .build());
    }

    /**
     * GET /api/states/type/{type}
     * Get states by type (STATE or UT)
     */
    @GetMapping("/type/{type}")
    public ResponseEntity<ApiResponseDTO> getByType(@PathVariable String type) {
        List<State> states = stateRepo.findByType(type.toUpperCase());
        return ResponseEntity.ok(ApiResponseDTO.builder()
                .success(true)
                .message("States of type " + type + " retrieved")
                .data(states)
                .build());
    }

    /**
     * GET /api/states/{id}
     * Get state by ID
     */
    @GetMapping("/{id}")
    public ResponseEntity<ApiResponseDTO> getById(@PathVariable String id) {
        return stateRepo.findById(id)
                .map(state -> ResponseEntity.ok(ApiResponseDTO.builder()
                        .success(true)
                        .message("State retrieved")
                        .data(state)
                        .build()))
                .orElse(ResponseEntity.status(404).body(ApiResponseDTO.builder()
                        .success(false)
                        .message("State not found")
                        .build()));
    }

    /**
     * GET /api/states/code/{code}
     * Get state by state code (e.g. MH, DL)
     */
    @GetMapping("/code/{code}")
    public ResponseEntity<ApiResponseDTO> getByCode(@PathVariable String code) {
        return stateRepo.findByCode(code.toUpperCase())
                .map(state -> ResponseEntity.ok(ApiResponseDTO.builder()
                        .success(true)
                        .message("State retrieved")
                        .data(state)
                        .build()))
                .orElse(ResponseEntity.status(404).body(ApiResponseDTO.builder()
                        .success(false)
                        .message("State not found with code: " + code)
                        .build()));
    }

    /**
     * POST /api/states
     * Create or update a state (admin only)
     */
    @PostMapping
    public ResponseEntity<ApiResponseDTO> createState(@RequestBody State state) {
        if (state.getCreatedAt() == null) {
            state.setCreatedAt(new Date());
        }
        // Auto-generate ID from name if not set
        if (state.getId() == null || state.getId().isEmpty()) {
            state.setId(state.getName().toLowerCase()
                    .replaceAll("[^a-z0-9\\s]", "")
                    .replaceAll("\\s+", "-"));
        }
        State saved = stateRepo.save(state);
        return ResponseEntity.ok(ApiResponseDTO.builder()
                .success(true)
                .message("State created successfully")
                .data(saved)
                .build());
    }

    /**
     * PUT /api/states/{id}
     * Update a state (admin only)
     */
    @PutMapping("/{id}")
    public ResponseEntity<ApiResponseDTO> updateState(@PathVariable String id, @RequestBody State state) {
        if (!stateRepo.existsById(id)) {
            return ResponseEntity.status(404).body(ApiResponseDTO.builder()
                    .success(false)
                    .message("State not found")
                    .build());
        }
        state.setId(id);
        state.setUpdatedAt(new Date());
        State updated = stateRepo.save(state);
        return ResponseEntity.ok(ApiResponseDTO.builder()
                .success(true)
                .message("State updated successfully")
                .data(updated)
                .build());
    }

    /**
     * DELETE /api/states/{id}
     * Delete a state (admin only)
     */
    @DeleteMapping("/{id}")
    public ResponseEntity<ApiResponseDTO> deleteState(@PathVariable String id) {
        if (!stateRepo.existsById(id)) {
            return ResponseEntity.status(404).body(ApiResponseDTO.builder()
                    .success(false)
                    .message("State not found")
                    .build());
        }
        stateRepo.deleteById(id);
        return ResponseEntity.ok(ApiResponseDTO.builder()
                .success(true)
                .message("State deleted successfully")
                .build());
    }
}
