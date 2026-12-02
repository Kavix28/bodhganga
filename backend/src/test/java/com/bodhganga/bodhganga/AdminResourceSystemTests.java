package com.bodhganga.bodhganga;

import com.bodhganga.bodhganga.entity.Product;
import com.bodhganga.bodhganga.entity.State;
import com.bodhganga.bodhganga.repo.ProductRepo;
import com.bodhganga.bodhganga.repo.StateRepo;
import com.bodhganga.bodhganga.services.AdminResourceService;
import com.bodhganga.bodhganga.services.S3RecoveryService;
import com.bodhganga.bodhganga.services.S3Service;
import com.bodhganga.bodhganga.services.SelfHealingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.io.InputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes = BodhgangaApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
public class AdminResourceSystemTests {

        @Autowired
        private MockMvc mockMvc;

        @Autowired
        private ProductRepo productRepo;

        @Autowired
        private StateRepo stateRepo;

        @Autowired
        private AdminResourceService adminResourceService;

        @Autowired
        private MongoTemplate mongoTemplate;

        @MockBean
        private S3Service s3Service;

        private static final byte[] VALID_PDF_BYTES = "%PDF-1.4\n1 0 obj\n<< /Type /Catalog >>\nendobj\ntrailer\n<< /Root 1 0 R >>\n%%EOF"
                        .getBytes();
        private static final byte[] INVALID_PDF_BYTES = "THIS IS PLAIN TEXT NOT A PDF DOCUMENT".getBytes();

        @BeforeEach
        void setUp() {
                productRepo.deleteAll();
                stateRepo.deleteAll();

                // Seed test state (Maharashtra with Akola & Amravati)
                State mh = new State();
                mh.setId("maharashtra");
                mh.setName("Maharashtra");
                mh.setCode("MH");
                mh.setType("STATE");
                mh.setDistricts(Arrays.asList("Akola", "Amravati", "Nagpur", "Pune"));
                stateRepo.save(mh);

                // Seed test state (Madhya Pradesh with Bhopal)
                State mp = new State();
                mp.setId("madhya-pradesh");
                mp.setName("Madhya Pradesh");
                mp.setCode("MP");
                mp.setType("STATE");
                mp.setDistricts(Arrays.asList("Bhopal", "Indore"));
                stateRepo.save(mp);

                // Default mock S3 behavior
                when(s3Service.objectExists(anyString())).thenReturn(false);
                when(s3Service.uploadFileWithKey(any(InputStream.class), anyLong(), anyString(), anyString()))
                                .thenAnswer(invocation -> invocation.getArgument(2));
                when(s3Service.getS3Url(anyString()))
                                .thenAnswer(invocation -> "https://s3.amazonaws.com/test-bucket/"
                                                + invocation.getArgument(0));
                when(s3Service.generatePresignedGetUrl(anyString()))
                                .thenAnswer(invocation -> "https://s3.amazonaws.com/test-bucket/"
                                                + invocation.getArgument(0) + "?presigned=true");
                when(s3Service.generatePresignedUrl(anyString()))
                                .thenAnswer(invocation -> "https://s3.amazonaws.com/test-bucket/"
                                                + invocation.getArgument(0) + "?presigned=true");
                when(s3Service.getObjectKey(anyString()))
                                .thenAnswer(invocation -> invocation.getArgument(0));
        }

        @Test
        void testNonAdminAccessForbidden() throws Exception {
                MockMultipartFile file = new MockMultipartFile("file", "test.pdf", "application/pdf", VALID_PDF_BYTES);

                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(file)
                                .param("stateSlug", "maharashtra")
                                .param("districtSlug", "akola")
                                .param("isFree", "true")
                                .param("title", "Test File"))
                                .andExpect(status().isForbidden());
        }

        @Test
        @WithMockUser(authorities = "ROLE_ADMIN")
        void testAdminAccessAllowedWithValidData() throws Exception {
                MockMultipartFile file = new MockMultipartFile("file", "akola_notes.pdf", "application/pdf",
                                VALID_PDF_BYTES);

                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(file)
                                .param("stateSlug", "maharashtra")
                                .param("districtSlug", "akola")
                                .param("isFree", "true")
                                .param("title", "Akola District Free Notes")
                                .param("category", "Notes"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.success").value(true))
                                .andExpect(jsonPath("$.data.stateSlug").value("maharashtra"))
                                .andExpect(jsonPath("$.data.districtSlug").value("akola"))
                                .andExpect(jsonPath("$.data.isFree").value(true))
                                .andExpect(jsonPath("$.data.price").value(0.0))
                                .andExpect(jsonPath("$.data.published").value(true))
                                .andExpect(jsonPath("$.data.contentHash").exists());

                assertEquals(1, productRepo.count());
                Product p = productRepo.findAll().get(0);
                assertEquals("Maharashtra", p.getState());
                assertEquals("Akola", p.getDistrict());
                assertEquals(0.0, p.getPrice());
                assertNotNull(p.getContentHash());
        }

        @Test
        @WithMockUser(authorities = "ROLE_ADMIN")
        void testInvalidStateRejected() throws Exception {
                MockMultipartFile file = new MockMultipartFile("file", "test.pdf", "application/pdf", VALID_PDF_BYTES);

                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(file)
                                .param("stateSlug", "atlantis")
                                .param("districtSlug", "akola")
                                .param("isFree", "true")
                                .param("title", "Invalid State Test"))
                                .andExpect(status().isBadRequest())
                                .andExpect(jsonPath("$.success").value(false))
                                .andExpect(jsonPath("$.error")
                                                .value(org.hamcrest.Matchers.containsString("INVALID_STATE")));
        }

        @Test
        @WithMockUser(authorities = "ROLE_ADMIN")
        void testDistrictNotBelongingToStateRejected() throws Exception {
                MockMultipartFile file = new MockMultipartFile("file", "test.pdf", "application/pdf", VALID_PDF_BYTES);

                // Bhopal is in MP, not Maharashtra
                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(file)
                                .param("stateSlug", "maharashtra")
                                .param("districtSlug", "bhopal")
                                .param("isFree", "true")
                                .param("title", "Invalid District Test"))
                                .andExpect(status().isBadRequest())
                                .andExpect(jsonPath("$.success").value(false))
                                .andExpect(jsonPath("$.error")
                                                .value(org.hamcrest.Matchers.containsString("INVALID_DISTRICT")));
        }

        @Test
        @WithMockUser(authorities = "ROLE_ADMIN")
        void testImageUploadSuccess() throws Exception {
                byte[] pngBytes = new byte[] { (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 0, 0, 0, 13, 'I',
                                'H', 'D', 'R' };
                MockMultipartFile file = new MockMultipartFile("file", "mh_art.png", "image/png", pngBytes);

                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(file)
                                .param("stateSlug", "maharashtra")
                                .param("districtSlug", "general")
                                .param("isFree", "true")
                                .param("title", "State Art Image")
                                .param("category", "Art & Culture"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.success").value(true))
                                .andExpect(jsonPath("$.data.type").value("IMAGE"))
                                .andExpect(jsonPath("$.data.contentType").value("IMAGE"));

                assertEquals(1, productRepo.count());
                Product p = productRepo.findAll().get(0);
                assertEquals("IMAGE", p.getType());
                assertEquals("png", p.getFileExtension());
        }

        @Test
        @WithMockUser(authorities = "ROLE_ADMIN")
        void testAudioUploadSuccess() throws Exception {
                byte[] mp3Bytes = new byte[] { 'I', 'D', '3', 0x04, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00 };
                MockMultipartFile file = new MockMultipartFile("file", "history_lecture.mp3", "audio/mpeg", mp3Bytes);

                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(file)
                                .param("stateSlug", "maharashtra")
                                .param("districtSlug", "general")
                                .param("isFree", "true")
                                .param("title", "State History Lecture Audio")
                                .param("category", "History"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.success").value(true))
                                .andExpect(jsonPath("$.data.type").value("AUDIO"));

                assertEquals(1, productRepo.count());
                Product p = productRepo.findAll().get(0);
                assertEquals("AUDIO", p.getType());
                assertEquals("mp3", p.getFileExtension());
        }

        @Test
        @WithMockUser(authorities = "ROLE_ADMIN")
        void testVideoUploadSuccess() throws Exception {
                byte[] mp4Bytes = new byte[] { 0, 0, 0, 32, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm' };
                MockMultipartFile file = new MockMultipartFile("file", "tour_guide.mp4", "video/mp4", mp4Bytes);

                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(file)
                                .param("stateSlug", "maharashtra")
                                .param("districtSlug", "akola")
                                .param("isFree", "true")
                                .param("title", "Akola Fort Video Tour")
                                .param("category", "Free"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.success").value(true))
                                .andExpect(jsonPath("$.data.type").value("VIDEO"));

                assertEquals(1, productRepo.count());
                Product p = productRepo.findAll().get(0);
                assertEquals("VIDEO", p.getType());
                assertEquals("mp4", p.getFileExtension());
        }

        @Test
        @WithMockUser(authorities = "ROLE_ADMIN")
        void testUnsupportedExtensionRejected() throws Exception {
                MockMultipartFile file = new MockMultipartFile("file", "script.exe", "application/octet-stream",
                                "MALICIOUS CODE".getBytes());

                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(file)
                                .param("stateSlug", "maharashtra")
                                .param("districtSlug", "akola")
                                .param("isFree", "true")
                                .param("title", "Executable File Test"))
                                .andExpect(status().isBadRequest())
                                .andExpect(jsonPath("$.success").value(false))
                                .andExpect(jsonPath("$.error")
                                                .value(org.hamcrest.Matchers.containsString("UNSUPPORTED_FORMAT")));
        }

        @Test
        @WithMockUser(authorities = "ROLE_ADMIN")
        void testInvalidPdfBytesRejected() throws Exception {
                MockMultipartFile file = new MockMultipartFile("file", "fake.pdf", "application/pdf",
                                INVALID_PDF_BYTES);

                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(file)
                                .param("stateSlug", "maharashtra")
                                .param("districtSlug", "akola")
                                .param("isFree", "true")
                                .param("title", "Fake PDF Header Test"))
                                .andExpect(status().isBadRequest())
                                .andExpect(jsonPath("$.success").value(false))
                                .andExpect(jsonPath("$.error")
                                                .value(org.hamcrest.Matchers.containsString("INVALID_FILE_SIGNATURE")));
        }

        @Test
        @WithMockUser(authorities = "ROLE_ADMIN")
        void testEmptyFileRejected() throws Exception {
                MockMultipartFile file = new MockMultipartFile("file", "empty.pdf", "application/pdf", new byte[0]);

                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(file)
                                .param("stateSlug", "maharashtra")
                                .param("districtSlug", "akola")
                                .param("isFree", "true")
                                .param("title", "Empty File Test"))
                                .andExpect(status().isBadRequest())
                                .andExpect(jsonPath("$.success").value(false))
                                .andExpect(jsonPath("$.error")
                                                .value(org.hamcrest.Matchers.containsString("INVALID_FILE")));
        }

        @Test
        @WithMockUser(authorities = "ROLE_ADMIN")
        void testPaidPriceSemanticsEnforced() throws Exception {
                MockMultipartFile file = new MockMultipartFile("file", "paid_notes.pdf", "application/pdf",
                                VALID_PDF_BYTES);

                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(file)
                                .param("stateSlug", "maharashtra")
                                .param("districtSlug", "akola")
                                .param("isFree", "false")
                                .param("title", "Akola Premium Paid Bundle"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.data.isFree").value(false))
                                .andExpect(jsonPath("$.data.price").value(99.0));

                Product p = productRepo.findAll().get(0);
                assertFalse(p.isFree());
                assertEquals(99.0, p.getPrice());
        }

        @Test
        void testFilenameSanitizationAndS3KeyFormat() {
                String inputFilename = "../../../etc/passwd_malicious document!!.pdf";
                String cleanName = AdminResourceService.sanitizeFilename(inputFilename);
                assertFalse(cleanName.contains(".."));
                assertFalse(cleanName.contains("/"));
                assertFalse(cleanName.contains("\\"));
                assertTrue(cleanName.endsWith(".pdf"));
        }

        @Test
        @WithMockUser(authorities = "ROLE_ADMIN")
        void testSha256IdempotentDuplicateDetection() throws Exception {
                MockMultipartFile file1 = new MockMultipartFile("file", "file1.pdf", "application/pdf",
                                VALID_PDF_BYTES);

                // First Upload
                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(file1)
                                .param("stateSlug", "maharashtra")
                                .param("districtSlug", "akola")
                                .param("isFree", "true")
                                .param("title", "Original Resource"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.isDuplicate").value(false));

                assertEquals(1, productRepo.count());
                Product first = productRepo.findAll().get(0);

                // Second Upload with exact same file bytes, state, district, and isFree
                MockMultipartFile file2 = new MockMultipartFile("file", "different_name.pdf", "application/pdf",
                                VALID_PDF_BYTES);

                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(file2)
                                .param("stateSlug", "maharashtra")
                                .param("districtSlug", "akola")
                                .param("isFree", "true")
                                .param("title", "Duplicate Resource Title"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.isDuplicate").value(true))
                                .andExpect(jsonPath("$.data.id").value(first.getId()));

                // Ensure Mongo still contains exactly 1 product (no duplicate document created)
                assertEquals(1, productRepo.count());
                verify(s3Service, times(1)).uploadFileWithKey(any(), anyLong(), anyString(), anyString());
        }

        @Test
        void testS3CompensationOnMongoFailure() throws Exception {
                MockMultipartFile file = new MockMultipartFile("file", "test.pdf", "application/pdf", VALID_PDF_BYTES);

                ProductRepo mockProductRepo = mock(ProductRepo.class);
                StateRepo mockStateRepo = mock(StateRepo.class);
                S3Service mockS3Service = mock(S3Service.class);

                State mh = new State();
                mh.setId("maharashtra");
                mh.setName("Maharashtra");
                mh.setDistricts(List.of("Akola"));

                when(mockStateRepo.findById("maharashtra")).thenReturn(Optional.of(mh));
                when(mockStateRepo.findAll()).thenReturn(List.of(mh));
                when(mockProductRepo.findByStateSlugAndDistrictSlugAndIsFreeAndContentHash(anyString(), anyString(),
                                anyBoolean(), anyString()))
                                .thenReturn(Optional.empty());
                when(mockS3Service.uploadFileWithKey(any(), anyLong(), anyString(), anyString()))
                                .thenReturn("states/maharashtra/akola/free/test.pdf");

                // Simulate Mongo save throwing a Database Exception
                when(mockProductRepo.save(any())).thenThrow(new RuntimeException("Mongo connection dropped"));

                AdminResourceService service = new AdminResourceService(mockProductRepo, mockStateRepo, mockS3Service);

                assertThrows(RuntimeException.class, () -> service.uploadResource(
                                file, "maharashtra", "akola", true, "Notes", "Test Title", "Desc", true));

                // Verify compensation deletion was triggered
                verify(mockS3Service, times(1)).deleteObject(anyString());
        }

        @Test
        void testStateRemainsVisibleWithZeroProducts() throws Exception {
                // No products in productRepo
                assertEquals(0, productRepo.count());

                mockMvc.perform(get("/api/states/available"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$").isArray())
                                .andExpect(jsonPath("$[?(@.stateSlug == 'maharashtra')].notesCount").value(0))
                                .andExpect(jsonPath("$[?(@.stateSlug == 'madhya-pradesh')].notesCount").value(0));
        }

        @Test
        @WithMockUser(authorities = "ROLE_ADMIN")
        void testAutomaticTitleDerivedFromFilenameWhenTitleBlankOrOmitted() throws Exception {
                byte[] pngBytes = new byte[] { (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 0, 0, 0, 13, 'I',
                                'H', 'D', 'R' };
                MockMultipartFile file1 = new MockMultipartFile("file", "Khamb_Swarang_Festival_Hindi.png", "image/png",
                                pngBytes);

                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(file1)
                                .param("stateSlug", "maharashtra")
                                .param("districtSlug", "akola")
                                .param("isFree", "true"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.success").value(true))
                                .andExpect(jsonPath("$.data.title").value("Khamb_Swarang_Festival_Hindi"));

                MockMultipartFile file2 = new MockMultipartFile("file", "abc.test.pdf", "application/pdf",
                                VALID_PDF_BYTES);

                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(file2)
                                .param("stateSlug", "maharashtra")
                                .param("districtSlug", "akola")
                                .param("isFree", "true")
                                .param("title", "   "))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.success").value(true))
                                .andExpect(jsonPath("$.data.title").value("abc.test"));
        }

        @Test
        @WithMockUser(authorities = "ROLE_ADMIN")
        void testArchivedFreeReactivation() throws Exception {
                // 1. First upload a free resource
                MockMultipartFile file = new MockMultipartFile("file", "U_Kiang_Nangbah.png", "image/png",
                                new byte[] { (byte) 0x89, 'P', 'N', 'G', 1, 2, 3, 4 });

                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(file)
                                .param("stateSlug", "maharashtra")
                                .param("districtSlug", "akola")
                                .param("isFree", "true")
                                .param("title", "Initial Title"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.isDuplicate").value(false));

                Product original = productRepo.findAll().get(0);
                String originalId = original.getId();

                // Archive the product manually
                original.setArchived(true);
                original.setPublished(false);
                productRepo.save(original);

                // 2. Upload same bytes again with isFree=true and publish=true
                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(file)
                                .param("stateSlug", "maharashtra")
                                .param("districtSlug", "akola")
                                .param("isFree", "true")
                                .param("title", "Reactivated Title")
                                .param("publish", "true"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.success").value(true))
                                .andExpect(jsonPath("$.isDuplicate").value(false))
                                .andExpect(jsonPath("$.data.id").value(originalId))
                                .andExpect(jsonPath("$.data.isFree").value(true))
                                .andExpect(jsonPath("$.data.price").value(0.0))
                                .andExpect(jsonPath("$.data.published").value(true))
                                .andExpect(jsonPath("$.data.archived").value(false));

                assertEquals(1, productRepo.count());
                Product reactivated = productRepo.findById(originalId).orElseThrow();
                assertFalse(reactivated.isArchived());
                assertTrue(reactivated.isPublished());
                assertEquals("Reactivated Title", reactivated.getTitle());
                assertEquals("FREE_DISTRICT_CONTENT", reactivated.getContentArea());
                assertEquals(0.0, reactivated.getPrice());
        }

        @Test
        @WithMockUser(authorities = "ROLE_ADMIN")
        void testActiveFreeDuplicatePreserved() throws Exception {
                MockMultipartFile file = new MockMultipartFile("file", "active_file.pdf", "application/pdf",
                                VALID_PDF_BYTES);

                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(file)
                                .param("stateSlug", "maharashtra")
                                .param("districtSlug", "akola")
                                .param("isFree", "true"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.isDuplicate").value(false));

                assertEquals(1, productRepo.count());

                // Upload duplicate active file
                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(file)
                                .param("stateSlug", "maharashtra")
                                .param("districtSlug", "akola")
                                .param("isFree", "true"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.isDuplicate").value(true));

                assertEquals(1, productRepo.count());
        }

        @Test
        @WithMockUser(authorities = "ROLE_ADMIN")
        void testPaidAndFreeTierIsolation() throws Exception {
                // 1. Create an archived PAID resource
                MockMultipartFile file = new MockMultipartFile("file", "same_content.pdf", "application/pdf",
                                VALID_PDF_BYTES);

                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(file)
                                .param("stateSlug", "maharashtra")
                                .param("districtSlug", "akola")
                                .param("isFree", "false"))
                                .andExpect(status().isOk());

                Product paidProduct = productRepo.findAll().get(0);
                paidProduct.setArchived(true);
                paidProduct.setPublished(false);
                productRepo.save(paidProduct);

                assertEquals(1, productRepo.count());

                // 2. Upload same file bytes as FREE
                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(file)
                                .param("stateSlug", "maharashtra")
                                .param("districtSlug", "akola")
                                .param("isFree", "true"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.isDuplicate").value(false));

                // 3. Verify a NEW FREE product was created and the PAID product remains
                // archived & untouched
                assertEquals(2, productRepo.count());

                Product paidRefreshed = productRepo.findById(paidProduct.getId()).orElseThrow();
                assertTrue(paidRefreshed.isArchived());
                assertFalse(paidRefreshed.isFree());
                assertEquals(99.0, paidRefreshed.getPrice());
                assertEquals("PAID_DISTRICT_RESOURCES", paidRefreshed.getContentArea());

                Product freeNew = productRepo.findAll().stream()
                                .filter(p -> !p.getId().equals(paidProduct.getId()))
                                .findFirst().orElseThrow();
                assertFalse(freeNew.isArchived());
                assertTrue(freeNew.isFree());
                assertEquals(0.0, freeNew.getPrice());
                assertEquals("FREE_DISTRICT_CONTENT", freeNew.getContentArea());
        }

        @Test
        @WithMockUser(authorities = "ROLE_ADMIN")
        void testArchivedFreeWithPublishFalse() throws Exception {
                MockMultipartFile file = new MockMultipartFile("file", "draft_res.pdf", "application/pdf",
                                VALID_PDF_BYTES);

                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(file)
                                .param("stateSlug", "maharashtra")
                                .param("districtSlug", "akola")
                                .param("isFree", "true")
                                .param("publish", "true"))
                                .andExpect(status().isOk());

                Product original = productRepo.findAll().get(0);
                original.setArchived(true);
                productRepo.save(original);

                // Reactivate with publish=false
                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(file)
                                .param("stateSlug", "maharashtra")
                                .param("districtSlug", "akola")
                                .param("isFree", "true")
                                .param("publish", "false"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.isDuplicate").value(false))
                                .andExpect(jsonPath("$.data.published").value(false))
                                .andExpect(jsonPath("$.data.archived").value(false));

                Product reactivated = productRepo.findById(original.getId()).orElseThrow();
                assertFalse(reactivated.isArchived());
                assertFalse(reactivated.isPublished());
        }

        @Test
        @WithMockUser(authorities = "ROLE_ADMIN")
        void testS3ReuseOnReactivation() throws Exception {
                MockMultipartFile file = new MockMultipartFile("file", "s3_test.pdf", "application/pdf",
                                VALID_PDF_BYTES);

                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(file)
                                .param("stateSlug", "maharashtra")
                                .param("districtSlug", "akola")
                                .param("isFree", "true"))
                                .andExpect(status().isOk());

                Product original = productRepo.findAll().get(0);
                original.setArchived(true);
                productRepo.save(original);

                // Mock that S3 object ALREADY exists
                when(s3Service.objectExists(eq(original.getS3Key()))).thenReturn(true);
                reset(s3Service);
                when(s3Service.objectExists(eq(original.getS3Key()))).thenReturn(true);

                // Reactivate
                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(file)
                                .param("stateSlug", "maharashtra")
                                .param("districtSlug", "akola")
                                .param("isFree", "true"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.isDuplicate").value(false));

                // Verify uploadFileWithKey was NOT called again for existing S3 object
                verify(s3Service, never()).uploadFileWithKey(any(), anyLong(), eq(original.getS3Key()), anyString());
        }

        @Test
        @WithMockUser(authorities = "ROLE_ADMIN")
        void testStateLevelUploadFourCategoriesSuccess() throws Exception {
                MockMultipartFile file = new MockMultipartFile("file", "state_geography.pdf", "application/pdf", VALID_PDF_BYTES);

                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(file)
                                .param("stateSlug", "maharashtra")
                                .param("districtSlug", "general")
                                .param("isFree", "true")
                                .param("title", "State Geography & Maps")
                                .param("category", "Geography"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.success").value(true))
                                .andExpect(jsonPath("$.data.category").value("Geography"))
                                .andExpect(jsonPath("$.data.districtSlug").value("general"));
        }

        @Test
        @WithMockUser(authorities = "ROLE_ADMIN")
        void testStateLevelUploadInvalidCategoryRejected() throws Exception {
                MockMultipartFile file = new MockMultipartFile("file", "state_invalid.pdf", "application/pdf", VALID_PDF_BYTES);

                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(file)
                                .param("stateSlug", "maharashtra")
                                .param("districtSlug", "general")
                                .param("isFree", "true")
                                .param("title", "State Invalid Category")
                                .param("category", "UnapprovedCategory"))
                                .andExpect(status().isBadRequest())
                                .andExpect(jsonPath("$.success").value(false))
                                .andExpect(jsonPath("$.error")
                                                .value(org.hamcrest.Matchers.containsString("INVALID_STATE_CATEGORY")));
        }

        @Test
        @WithMockUser(authorities = "ROLE_ADMIN")
        void testDistrictLevelUploadStateCategoryRejected() throws Exception {
                MockMultipartFile file = new MockMultipartFile("file", "district_history.pdf", "application/pdf", VALID_PDF_BYTES);

                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(file)
                                .param("stateSlug", "maharashtra")
                                .param("districtSlug", "akola")
                                .param("isFree", "true")
                                .param("title", "Akola District History Notes")
                                .param("category", "History"))
                                .andExpect(status().isBadRequest())
                                .andExpect(jsonPath("$.success").value(false))
                                .andExpect(jsonPath("$.error")
                                                .value(org.hamcrest.Matchers.containsString("INVALID_DISTRICT_CATEGORY")));
        }

        @Test
        @WithMockUser(authorities = "ROLE_ADMIN")
        void testDistrictLevelUploadFreeOrPaidSuccess() throws Exception {
                MockMultipartFile file = new MockMultipartFile("file", "akola_free.pdf", "application/pdf", VALID_PDF_BYTES);

                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(file)
                                .param("stateSlug", "maharashtra")
                                .param("districtSlug", "akola")
                                .param("isFree", "true")
                                .param("title", "Akola District Free Study Material")
                                .param("category", "Free"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.success").value(true))
                                .andExpect(jsonPath("$.data.category").value("Free"))
                                .andExpect(jsonPath("$.data.districtSlug").value("akola"));
        }

        private State seedOdishaBalangir() {
                State odisha = new State();
                odisha.setId("odisha");
                odisha.setName("Odisha");
                odisha.setCode("OR");
                odisha.setType("STATE");
                odisha.setDistricts(Arrays.asList("Angul", "Balangir", "Cuttack", "Puri"));
                return stateRepo.save(odisha);
        }

        @Test
        @WithMockUser(authorities = "ROLE_ADMIN")
        void testOdishaBalangirReclassificationWithPublishNowPublishesAndCanonicalizes() throws Exception {
                seedOdishaBalangir();

                byte[] docBytes = "%PDF-1.4\nBalangir District Geography & Notes\n%%EOF".getBytes();
                String hash = AdminResourceService.calculateSha256(docBytes);

                Product legacyUnpublished = new Product();
                legacyUnpublished.setTitle("Balangir Legacy Notes");
                legacyUnpublished.setState("Odisha");
                legacyUnpublished.setStateSlug("odisha");
                legacyUnpublished.setDistrict("Balangir");
                legacyUnpublished.setDistrictSlug("balangir");
                legacyUnpublished.setCategory("Free Resources");
                legacyUnpublished.setFree(true);
                legacyUnpublished.setPrice(0.0);
                legacyUnpublished.setPublished(false);
                legacyUnpublished.setArchived(false);
                legacyUnpublished.setIsDeleted(false);
                legacyUnpublished.setChecksum(hash);
                legacyUnpublished.setS3Key("odisha/balangir/free/balangir_notes.pdf");
                legacyUnpublished.setStorageKey("odisha/balangir/free/balangir_notes.pdf");
                legacyUnpublished = productRepo.save(legacyUnpublished);

                MockMultipartFile file = new MockMultipartFile("file", "balangir_notes.pdf", "application/pdf", docBytes);

                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(file)
                                .param("stateSlug", "odisha")
                                .param("districtSlug", "balangir")
                                .param("resourceScope", "DISTRICT")
                                .param("isFree", "true")
                                .param("category", "Free")
                                .param("title", "Balangir Notes")
                                .param("publishNow", "true"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.success").value(true))
                                .andExpect(jsonPath("$.isDuplicate").value(false))
                                .andExpect(jsonPath("$.isReclassified").value(true))
                                .andExpect(jsonPath("$.data.id").value(legacyUnpublished.getId()))
                                .andExpect(jsonPath("$.data.published").value(true))
                                .andExpect(jsonPath("$.data.isPublished").value(true))
                                .andExpect(jsonPath("$.data.archived").value(false))
                                .andExpect(jsonPath("$.data.state").value("Odisha"))
                                .andExpect(jsonPath("$.data.stateSlug").value("odisha"))
                                .andExpect(jsonPath("$.data.district").value("Balangir"))
                                .andExpect(jsonPath("$.data.districtSlug").value("balangir"))
                                .andExpect(jsonPath("$.data.resourceScope").value("DISTRICT"))
                                .andExpect(jsonPath("$.data.s3Key")
                                                .value(org.hamcrest.Matchers.startsWith("states/odisha/balangir/free/")));

                Product healed = productRepo.findById(legacyUnpublished.getId()).orElseThrow();
                assertTrue(healed.hasSyncedPublishedFlags());
                assertFalse(healed.isArchived());
                assertTrue(healed.getS3Key().startsWith("states/odisha/balangir/free/"));

                mockMvc.perform(get("/api/admin/resources/state/odisha/district/balangir"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.data", org.hamcrest.Matchers.hasSize(1)))
                                .andExpect(jsonPath("$.data[0].id").value(legacyUnpublished.getId()))
                                .andExpect(jsonPath("$.data[0].isPublished").value(true));

                mockMvc.perform(get("/api/products/state/odisha/district/balangir"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.data", org.hamcrest.Matchers.hasSize(1)))
                                .andExpect(jsonPath("$.data[0].id").value(legacyUnpublished.getId()));
        }

        @Test
        @WithMockUser(authorities = "ROLE_ADMIN")
        void testDesyncedIsPublishedFalseHealedOnReupload() throws Exception {
                seedOdishaBalangir();

                byte[] docBytes = "%PDF-1.4\nBalangir Desynced Flags\n%%EOF".getBytes();
                String hash = AdminResourceService.calculateSha256(docBytes);

                Product desynced = new Product();
                desynced.setTitle("Balangir Desynced");
                desynced.setState("Odisha");
                desynced.setStateSlug("odisha");
                desynced.setDistrict("Balangir");
                desynced.setDistrictSlug("balangir");
                desynced.setResourceScope(Product.SCOPE_DISTRICT);
                desynced.setContentArea("FREE_DISTRICT_CONTENT");
                desynced.setCategory("Free");
                desynced.setCategorySlug("free");
                desynced.setSectionSlug("free");
                desynced.setFree(true);
                desynced.setPrice(0.0);
                desynced.setPublished(true);
                desynced.setArchived(false);
                desynced.setIsDeleted(false);
                desynced.setContentHash(hash);
                desynced.setS3Key("states/odisha/balangir/free/desynced.pdf");
                desynced.setStorageKey("states/odisha/balangir/free/desynced.pdf");
                desynced = productRepo.save(desynced);

                // Force raw MongoDB state: isPublished=false while published=true
                mongoTemplate.updateFirst(
                                Query.query(Criteria.where("_id").is(desynced.getId())),
                                new Update().set("isPublished", false),
                                Product.class);

                MockMultipartFile file = new MockMultipartFile("file", "desynced.pdf", "application/pdf", docBytes);
                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(file)
                                .param("stateSlug", "odisha")
                                .param("districtSlug", "balangir")
                                .param("resourceScope", "DISTRICT")
                                .param("isFree", "true")
                                .param("category", "Free")
                                .param("publish", "true"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.data.published").value(true))
                                .andExpect(jsonPath("$.data.isPublished").value(true));

                Product reloaded = productRepo.findById(desynced.getId()).orElseThrow();
                assertTrue(reloaded.hasSyncedPublishedFlags(), "Both isPublished and published must be true in MongoDB");

                mockMvc.perform(get("/api/products/state/odisha/district/balangir"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.data", org.hamcrest.Matchers.hasSize(1)));
        }

        @Test
        @WithMockUser(authorities = "ROLE_ADMIN")
        void testAdminCatalogShowsUnpublishedAndLegacyS3KeysWhilePublicFiltersPublished() throws Exception {
                seedOdishaBalangir();

                Product legacyUnpublished = new Product();
                legacyUnpublished.setTitle("Legacy Unpublished Item");
                legacyUnpublished.setState("Odisha");
                legacyUnpublished.setStateSlug("odisha");
                legacyUnpublished.setDistrict("Balangir");
                legacyUnpublished.setDistrictSlug("balangir");
                legacyUnpublished.setResourceScope(Product.SCOPE_DISTRICT);
                legacyUnpublished.setCategory("Free");
                legacyUnpublished.setFree(true);
                legacyUnpublished.setPrice(0.0);
                legacyUnpublished.setPublished(false);
                legacyUnpublished.setArchived(false);
                legacyUnpublished.setS3Key("odisha/balangir/free/legacy_unpublished.pdf");
                legacyUnpublished = productRepo.save(legacyUnpublished);

                Product legacyPublished = new Product();
                legacyPublished.setTitle("Legacy Published Item");
                legacyPublished.setState("Odisha");
                legacyPublished.setStateSlug("odisha");
                legacyPublished.setDistrict("Balangir");
                legacyPublished.setDistrictSlug("balangir");
                legacyPublished.setResourceScope(Product.SCOPE_DISTRICT);
                legacyPublished.setCategory("Paid");
                legacyPublished.setFree(false);
                legacyPublished.setPrice(99.0);
                legacyPublished.setPublished(true);
                legacyPublished.setArchived(false);
                legacyPublished.setS3Key("odisha/balangir/paid/legacy_published.pdf");
                legacyPublished = productRepo.save(legacyPublished);

                Product canonicalDraft = new Product();
                canonicalDraft.setTitle("Canonical Draft Item");
                canonicalDraft.setState("Odisha");
                canonicalDraft.setStateSlug("odisha");
                canonicalDraft.setDistrict("Balangir");
                canonicalDraft.setDistrictSlug("balangir");
                canonicalDraft.setResourceScope(Product.SCOPE_DISTRICT);
                canonicalDraft.setCategory("Free");
                canonicalDraft.setFree(true);
                canonicalDraft.setPrice(0.0);
                canonicalDraft.setPublished(false);
                canonicalDraft.setArchived(false);
                canonicalDraft.setS3Key("states/odisha/balangir/free/canonical_draft.pdf");
                canonicalDraft = productRepo.save(canonicalDraft);

                Product archivedItem = new Product();
                archivedItem.setTitle("Archived Item");
                archivedItem.setState("Odisha");
                archivedItem.setStateSlug("odisha");
                archivedItem.setDistrict("Balangir");
                archivedItem.setDistrictSlug("balangir");
                archivedItem.setResourceScope(Product.SCOPE_DISTRICT);
                archivedItem.setCategory("Free");
                archivedItem.setFree(true);
                archivedItem.setPrice(0.0);
                archivedItem.setPublished(false);
                archivedItem.setArchived(true);
                archivedItem.setS3Key("states/odisha/balangir/free/archived.pdf");
                productRepo.save(archivedItem);

                // Admin catalog must return all 3 active (non-archived) items regardless of isPublished or s3Key prefix
                mockMvc.perform(get("/api/admin/resources/state/odisha/district/balangir"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.success").value(true))
                                .andExpect(jsonPath("$.data", org.hamcrest.Matchers.hasSize(3)))
                                .andExpect(jsonPath("$.data[*].title", org.hamcrest.Matchers.hasItems(
                                                "Legacy Unpublished Item",
                                                "Legacy Published Item",
                                                "Canonical Draft Item")))
                                .andExpect(jsonPath("$.data[*].title",
                                                org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItem("Archived Item"))));

                // Public student endpoint must strictly return ONLY isPublished == true
                mockMvc.perform(get("/api/products/state/odisha/district/balangir"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.data", org.hamcrest.Matchers.hasSize(1)))
                                .andExpect(jsonPath("$.data[0].title").value("Legacy Published Item"));

                // Admin toggles Publish -> Unpublish on canonicalDraft
                mockMvc.perform(patch("/api/admin/resources/" + canonicalDraft.getId() + "/status")
                                .contentType("application/json")
                                .content("{\"publish\":true}"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.data.published").value(true))
                                .andExpect(jsonPath("$.data.isPublished").value(true));

                mockMvc.perform(get("/api/products/state/odisha/district/balangir"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.data", org.hamcrest.Matchers.hasSize(2)));

                mockMvc.perform(patch("/api/admin/resources/" + canonicalDraft.getId() + "/status")
                                .contentType("application/json")
                                .content("{\"publish\":false}"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.data.published").value(false))
                                .andExpect(jsonPath("$.data.isPublished").value(false));

                mockMvc.perform(get("/api/admin/resources/state/odisha/district/balangir"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.data", org.hamcrest.Matchers.hasSize(3)));

                mockMvc.perform(get("/api/products/state/odisha/district/balangir"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.data", org.hamcrest.Matchers.hasSize(1)));
        }

        @Test
        @WithMockUser(authorities = "ROLE_ADMIN")
        void testOdishaDistrictAndFileCountsAndStateEndpointCaseInsensitive() throws Exception {
                seedOdishaBalangir();

                Product upperDraft = new Product();
                upperDraft.setTitle("Balangir Uppercase State Draft");
                upperDraft.setState("Odisha");
                upperDraft.setStateSlug("Odisha");
                upperDraft.setDistrict("Balangir");
                upperDraft.setDistrictSlug("Balangir");
                upperDraft.setResourceScope(Product.SCOPE_DISTRICT);
                upperDraft.setCategory("Free");
                upperDraft.setFree(true);
                upperDraft.setPrice(0.0);
                upperDraft.setPublished(false);
                upperDraft.setArchived(false);
                upperDraft.setS3Key("odisha/balangir/free/upper_draft.pdf");
                productRepo.save(upperDraft);

                Product pubItem = new Product();
                pubItem.setTitle("Balangir Published Guide");
                pubItem.setState("Odisha");
                pubItem.setStateSlug("odisha");
                pubItem.setDistrict("Balangir");
                pubItem.setDistrictSlug("balangir");
                pubItem.setResourceScope(Product.SCOPE_DISTRICT);
                pubItem.setCategory("Paid");
                pubItem.setFree(false);
                pubItem.setPrice(99.0);
                pubItem.setPublished(true);
                pubItem.setArchived(false);
                pubItem.setS3Key("states/odisha/balangir/paid/pub_guide.pdf");
                productRepo.save(pubItem);

                Product stateHistory = new Product();
                stateHistory.setTitle("Odisha History Book");
                stateHistory.setState("Odisha");
                stateHistory.setStateSlug("odisha");
                stateHistory.setDistrict("general");
                stateHistory.setDistrictSlug("general");
                stateHistory.setResourceScope(Product.SCOPE_STATE);
                stateHistory.setCategory("History");
                stateHistory.setCategorySlug("history");
                stateHistory.setFree(true);
                stateHistory.setPrice(0.0);
                stateHistory.setPublished(false);
                stateHistory.setArchived(false);
                productRepo.save(stateHistory);

                // /api/states/available includes districtCount for Odisha (4 seeded districts)
                mockMvc.perform(get("/api/states/available"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$[?(@.stateSlug == 'odisha')].districtCount",
                                                org.hamcrest.Matchers.hasItem(4)));

                // Public /api/states/odisha/districts returns published-only pdfCount=1
                mockMvc.perform(get("/api/states/odisha/districts"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$[?(@.districtSlug == 'balangir')].pdfCount",
                                                org.hamcrest.Matchers.hasItem(1)));

                // Admin /api/admin/resources/state/odisha/districts includes unpublished & uppercase records -> 2
                mockMvc.perform(get("/api/admin/resources/state/odisha/districts"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.success").value(true))
                                .andExpect(jsonPath("$.data[?(@.districtSlug == 'balangir')].pdfCount",
                                                org.hamcrest.Matchers.hasItem(2)));

                // Admin /api/admin/resources/state/odisha returns state-level resources
                mockMvc.perform(get("/api/admin/resources/state/odisha"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.success").value(true))
                                .andExpect(jsonPath("$.data", org.hamcrest.Matchers.hasSize(1)))
                                .andExpect(jsonPath("$.data[0].title").value("Odisha History Book"));
        }

        @Test
        @WithMockUser(authorities = "ROLE_ADMIN")
        void testOdishaBalangirStrictFreePaidTierIsolationAndSameHashCoexistence() throws Exception {
                seedOdishaBalangir();

                MockMultipartFile freeFile = new MockMultipartFile("file", "1_Foundation_Notes.pdf", "application/pdf",
                                VALID_PDF_BYTES);
                MockMultipartFile paidFileSameBytes = new MockMultipartFile("file", "3_Mains_Writing_Model_Answer.pdf",
                                "application/pdf", VALID_PDF_BYTES);

                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(freeFile)
                                .param("stateSlug", "odisha")
                                .param("districtSlug", "balangir")
                                .param("resourceScope", "DISTRICT")
                                .param("isFree", "true")
                                .param("category", "Free")
                                .param("title", "1- Foundation Notes")
                                .param("publishNow", "true"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.isDuplicate").value(false))
                                .andExpect(jsonPath("$.isReclassified").value(false))
                                .andExpect(jsonPath("$.data.isFree").value(true))
                                .andExpect(jsonPath("$.data.price").value(0.0))
                                .andExpect(jsonPath("$.data.categorySlug").value("free"))
                                .andExpect(jsonPath("$.data.contentArea").value("FREE_DISTRICT_CONTENT"))
                                .andExpect(jsonPath("$.data.s3Key").value(org.hamcrest.Matchers.startsWith("states/odisha/balangir/free/")));

                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(paidFileSameBytes)
                                .param("stateSlug", "odisha")
                                .param("districtSlug", "balangir")
                                .param("resourceScope", "DISTRICT")
                                .param("isFree", "false")
                                .param("category", "Paid")
                                .param("price", "149")
                                .param("title", "3- Mains Writing Model Answer")
                                .param("publishNow", "true"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.isDuplicate").value(false))
                                .andExpect(jsonPath("$.isReclassified").value(false))
                                .andExpect(jsonPath("$.data.isFree").value(false))
                                .andExpect(jsonPath("$.data.price").value(149.0))
                                .andExpect(jsonPath("$.data.categorySlug").value("paid"))
                                .andExpect(jsonPath("$.data.contentArea").value("PAID_DISTRICT_RESOURCES"))
                                .andExpect(jsonPath("$.data.s3Key").value(org.hamcrest.Matchers.startsWith("states/odisha/balangir/paid/")));

                assertEquals(2, productRepo.count());

                // Strict tier filtering returns only the matching tier
                mockMvc.perform(get("/api/admin/resources/state/odisha/district/balangir").param("tier", "FREE"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.data", org.hamcrest.Matchers.hasSize(1)))
                                .andExpect(jsonPath("$.data[0].title").value("1- Foundation Notes"));

                mockMvc.perform(get("/api/admin/resources/state/odisha/district/balangir").param("tier", "PAID"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.data", org.hamcrest.Matchers.hasSize(1)))
                                .andExpect(jsonPath("$.data[0].title").value("3- Mains Writing Model Answer"));

                mockMvc.perform(get("/api/products/state/odisha/district/balangir").param("tier", "PAID"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.data", org.hamcrest.Matchers.hasSize(1)))
                                .andExpect(jsonPath("$.data[0].title").value("3- Mains Writing Model Answer"));
        }

        @Test
        @WithMockUser(authorities = "ROLE_ADMIN")
        void testPermanentDeleteAndBulkPurgeCleansMongoAndUnreferencedS3Keys() throws Exception {
                seedOdishaBalangir();

                byte[] freeBytes1 = "%PDF-1.4\nFree 1\n%%EOF".getBytes();
                byte[] freeBytes2 = "%PDF-1.4\nFree 2\n%%EOF".getBytes();
                byte[] paidBytes = "%PDF-1.4\nPaid 1\n%%EOF".getBytes();

                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(new MockMultipartFile("file", "free1.pdf", "application/pdf", freeBytes1))
                                .param("stateSlug", "odisha").param("districtSlug", "balangir")
                                .param("isFree", "true").param("category", "Free").param("title", "Free 1"))
                                .andExpect(status().isOk());
                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(new MockMultipartFile("file", "free2.pdf", "application/pdf", freeBytes2))
                                .param("stateSlug", "odisha").param("districtSlug", "balangir")
                                .param("isFree", "true").param("category", "Free").param("title", "Free 2"))
                                .andExpect(status().isOk());
                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(new MockMultipartFile("file", "paid1.pdf", "application/pdf", paidBytes))
                                .param("stateSlug", "odisha").param("districtSlug", "balangir")
                                .param("isFree", "false").param("category", "Paid").param("title", "Paid 1"))
                                .andExpect(status().isOk());

                Product free1 = productRepo.findAll().stream().filter(p -> "Free 1".equals(p.getTitle())).findFirst().orElseThrow();

                mockMvc.perform(delete("/api/admin/resources/" + free1.getId()).param("deleteFromS3", "true"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.success").value(true))
                                .andExpect(jsonPath("$.data.deleted").value(true))
                                .andExpect(jsonPath("$.data.s3DeletedCount").value(1));

                assertFalse(productRepo.existsById(free1.getId()));
                verify(s3Service, times(1)).deleteObject(free1.getS3Key());

                // Purge remaining FREE items in Balangir -> deletes Free 2, keeps Paid 1 untouched
                mockMvc.perform(delete("/api/admin/resources/purge")
                                .param("scope", "DISTRICT")
                                .param("stateSlug", "odisha")
                                .param("districtSlug", "balangir")
                                .param("tier", "FREE")
                                .param("deleteFromS3", "true"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.success").value(true))
                                .andExpect(jsonPath("$.data.deletedCount").value(1))
                                .andExpect(jsonPath("$.data.s3DeletedCount").value(1));

                List<Product> remaining = productRepo.findAll();
                assertEquals(1, remaining.size());
                assertEquals("Paid 1", remaining.get(0).getTitle());
        }

        @Test
        @WithMockUser(authorities = "ROLE_USER")
        void testNonAdminCannotDeleteOrPurgeResources() throws Exception {
                mockMvc.perform(delete("/api/admin/resources/some-id").param("deleteFromS3", "true"))
                                .andExpect(status().isForbidden());
                mockMvc.perform(delete("/api/admin/resources/purge")
                                .param("scope", "DISTRICT").param("stateSlug", "odisha").param("districtSlug", "balangir"))
                                .andExpect(status().isForbidden());
        }

        @Test
        @WithMockUser(authorities = "ROLE_ADMIN")
        void testBackgroundSyncAndRecoveryNeverAlterAdminManagedResources() throws Exception {
                seedOdishaBalangir();

                MockMultipartFile paidFile = new MockMultipartFile("file", "2_Advanced_MCQ_Bank.pdf",
                                "application/pdf", VALID_PDF_BYTES);
                mockMvc.perform(multipart("/api/admin/resources/upload")
                                .file(paidFile)
                                .param("stateSlug", "odisha")
                                .param("districtSlug", "balangir")
                                .param("isFree", "false")
                                .param("category", "Paid")
                                .param("title", "2- Advanced MCQ Bank")
                                .param("publishNow", "true"))
                                .andExpect(status().isOk());

                Product adminDoc = productRepo.findAll().get(0);
                assertTrue(adminDoc.isAdminManaged());
                when(s3Service.listObjects()).thenReturn(List.of(adminDoc.getS3Key()));

                S3RecoveryService recoveryService = new S3RecoveryService(s3Service, productRepo);
                S3RecoveryService.RecoveryResult recoveryResult = recoveryService.recoverS3ObjectsToProducts();
                assertEquals(0, recoveryResult.getImported());

                SelfHealingService selfHealingService = new SelfHealingService(productRepo, s3Service);
                selfHealingService.runSelfHealingAudit();

                Product reloaded = productRepo.findById(adminDoc.getId()).orElseThrow();
                assertTrue(reloaded.hasSyncedPublishedFlags());
                assertFalse(reloaded.isArchived());
                assertFalse(Boolean.TRUE.equals(reloaded.getIsDeleted()));
                assertFalse(reloaded.isFree());
                assertEquals("Admin Direct Upload", reloaded.getSource());
        }
}
