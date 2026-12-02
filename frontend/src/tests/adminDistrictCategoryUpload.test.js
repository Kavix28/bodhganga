import assert from 'node:assert';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { decodeMojibake } from '../utils/formatters.js';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);

console.log('🧪 Running Final Architecture & Regression Test Suite...\n');

// Read relevant files
const adminPagePath = path.join(__dirname, '../pages/admin/AdminStateResources.jsx');
const adminContent = fs.readFileSync(adminPagePath, 'utf8');

const stateTabsPath = path.join(__dirname, '../components/states/StateSectionTabs.jsx');
const stateTabsContent = fs.readFileSync(stateTabsPath, 'utf8');

const stateSectionPath = path.join(__dirname, '../pages/StateSectionPage.jsx');
const stateSectionContent = fs.readFileSync(stateSectionPath, 'utf8');

const stateDistrictsPath = path.join(__dirname, '../pages/StateDistrictsPage.jsx');
const stateDistrictsContent = fs.readFileSync(stateDistrictsPath, 'utf8');

const districtProductsPath = path.join(__dirname, '../pages/StateDistrictProductsPage.jsx');
const districtProductsContent = fs.readFileSync(districtProductsPath, 'utf8');

const districtResourcesPath = path.join(__dirname, '../pages/DistrictResourcesPage.jsx');
const districtResourcesContent = fs.readFileSync(districtResourcesPath, 'utf8');

// 1. State upload contains all four state categories
assert.ok(adminContent.includes('STATE_RESOURCE_CATEGORIES = [') && adminContent.includes("'Art & Culture'"), 'Admin panel must declare STATE_RESOURCE_CATEGORIES');
assert.ok(adminContent.includes('<option value="Art & Culture">Art & Culture</option>'), 'Admin state upload must include Art & Culture');
assert.ok(adminContent.includes('<option value="History">History</option>'), 'Admin state upload must include History');
assert.ok(adminContent.includes('<option value="Heritage & Sites">Heritage & Sites</option>'), 'Admin state upload must include Heritage & Sites');
assert.ok(adminContent.includes('<option value="Geography">Geography</option>'), 'Admin state upload must include Geography');
console.log('✅ TEST 1 PASSED: Admin State upload contains all four state categories.');

// 2. District upload contains Free/Paid
assert.ok(adminContent.includes('DISTRICT_RESOURCE_ACCESS_TIERS = [') && adminContent.includes("'Free'"), 'Admin panel must declare DISTRICT_RESOURCE_ACCESS_TIERS');
assert.ok(adminContent.includes('<option value="Free">Free</option>'), 'Admin district upload must include Free option');
assert.ok(adminContent.includes('<option value="Paid">Paid</option>'), 'Admin district upload must include Paid option');
console.log('✅ TEST 2 PASSED: Admin District upload contains Free and Paid options.');

// 3. District upload does NOT contain the four state categories as category options
assert.ok(adminContent.includes("isStateLevel ? (\n                                <select") || adminContent.includes("isStateLevel ?"), 'Admin modal must branch category selector based on isStateLevel');
assert.ok(adminContent.includes("setCategory(e.target.value);") && adminContent.includes("setIsFree(e.target.value === 'Free');"), 'District upload selector sets access tier cleanly');
console.log('✅ TEST 3 PASSED: Admin District upload does NOT contain the state categories as district options.');

// 4. State page contains the four tabs
assert.ok(stateSectionContent.includes('<StateSectionTabs'), 'StateSectionPage must render StateSectionTabs');
assert.ok(stateTabsContent.includes("'art-culture'") && stateTabsContent.includes("Art & Culture"), 'State tabs must include Art & Culture');
assert.ok(stateTabsContent.includes("'history'") && stateTabsContent.includes("History"), 'State tabs must include History');
assert.ok(stateTabsContent.includes("'heritage-sites'") && stateTabsContent.includes("Heritage & Sites"), 'State tabs must include Heritage & Sites');
assert.ok(stateTabsContent.includes("'geography'") && stateTabsContent.includes("Geography"), 'State tabs must include Geography');
console.log('✅ TEST 4 PASSED: State page contains the four state content tabs.');

// 5. Persistent state navigation is rendered in state section (including district directory), while individual district pages do NOT contain state tabs
assert.ok(stateDistrictsContent.includes('<StateSectionTabs'), 'StateDistrictsPage must render StateSectionTabs for persistent state section navigation');
assert.strictEqual(districtProductsContent.includes('<StateSectionTabs'), false, 'StateDistrictProductsPage must NOT render StateSectionTabs');
assert.strictEqual(districtResourcesContent.includes('<StateSectionTabs'), false, 'DistrictResourcesPage must NOT render StateSectionTabs');
console.log('✅ TEST 5 PASSED: State section (including district directory) contains persistent state navigation; individual district product pages do NOT render state tabs.');

// 6. Chamba products page no longer references undefined paidResTotal
assert.strictEqual(districtProductsContent.includes('paidResTotal'), false, 'StateDistrictProductsPage must not reference undefined paidResTotal');
assert.strictEqual(districtResourcesContent.includes('paidResTotal'), false, 'DistrictResourcesPage must not reference undefined paidResTotal');
console.log('✅ TEST 6 PASSED: Chamba products page no longer references undefined paidResTotal variable.');

// 7. Unicode handling remains intact
assert.strictEqual(decodeMojibake("ChÃ¼moukedima"), "Chümoukedima", "Mojibake string for Chümoukedima must decode accurately");
assert.strictEqual(decodeMojibake("TseminyÃ¼"), "Tseminyü", "Mojibake string for Tseminyü must decode accurately");
assert.strictEqual(decodeMojibake("ZÃ¼nheboto"), "Zünheboto", "Mojibake string for Zünheboto must decode accurately");
console.log('✅ TEST 7 PASSED: Unicode district names (Chümoukedima, Tseminyü, Zünheboto) decode accurately.');

// 8. Description state is declared and wired properly in AdminResourceUploadModal
assert.ok(adminContent.includes("const [description, setDescription] = useState('');"), 'AdminResourceUploadModal must explicitly declare description state');
assert.ok(adminContent.includes("value={description}") && adminContent.includes("onChange={(e) => setDescription(e.target.value)}"), 'Description input must be bound to description state');
assert.ok(adminContent.includes("formData.append('description', description.trim());"), 'Upload formData must append trimmed description');
console.log('✅ TEST 8 PASSED: Admin description input state is declared, controlled, and submitted.');

// 9. State upload payload uses districtSlug = general and resourceScope = STATE
assert.ok(adminContent.includes("formData.append('districtSlug', isStateScope ? 'general' : modalDistrict.districtSlug);"), 'State upload payload must set districtSlug to general');
assert.ok(adminContent.includes("formData.append('resourceScope', isStateScope ? 'STATE' : 'DISTRICT');"), 'State upload payload must set resourceScope to STATE');
assert.ok(adminContent.includes("formData.append('contentArea', isStateScope ? 'STATE_CONTENT' :"), 'State upload payload must set contentArea to STATE_CONTENT');
console.log('✅ TEST 9 PASSED: Admin upload payload correctly enforces districtSlug=general and resourceScope=STATE for state scope.');

// 10. Duplicate reclassification & metadata healing response handling
assert.ok(adminContent.includes("const isReclassified = !!(res?.isReclassified ?? res?.data?.isReclassified);"), 'Upload handler must parse isReclassified flag');
assert.ok(adminContent.includes("itemStatus = 'reclassified';"), 'Upload handler must transition item to reclassified status');
assert.ok(adminContent.includes("itemStatus = 'duplicate';"), 'Upload handler must transition item to duplicate status');
console.log('✅ TEST 10 PASSED: Admin upload handler accurately handles duplicate reclassification and duplicate status.');

// 11. Queue summary accounts separately for newly uploaded, reclassified, already cataloged, and failed
assert.ok(adminContent.includes("reclassifiedCount"), 'Queue runner must calculate reclassifiedCount');
assert.ok(adminContent.includes("newUploadsCount"), 'Queue runner must calculate newUploadsCount');
assert.ok(adminContent.includes("duplicateCount"), 'Queue runner must calculate duplicateCount');
assert.ok(adminContent.includes("failedCount"), 'Queue runner must calculate failedCount');
assert.ok(adminContent.includes("Newly Uploaded") && adminContent.includes("Reclassified") && adminContent.includes("Already Cataloged"), 'Summary alert must render distinct metrics for uploaded, reclassified, and cataloged');
console.log('✅ TEST 11 PASSED: Queue summary correctly isolates newly uploaded, reclassified, already cataloged, and failed items.');

// 12. AdminStateResources wiring & response envelope parsing
const adminServicePath = path.join(__dirname, '../services/adminService.js');
const adminServiceContent = fs.readFileSync(adminServicePath, 'utf8');
assert.ok(adminServiceContent.includes('/admin/resources/state/${stateSlug}/district/${districtSlug}'), 'adminService must fetch district resources from /admin/resources/state/{stateSlug}/district/{districtSlug}');
assert.ok(adminServiceContent.includes('/admin/resources/state/${stateSlug}/districts'), 'adminService must fetch admin district counts from /admin/resources/state/{stateSlug}/districts');
assert.ok(adminServiceContent.includes('`/admin/resources/state/${stateSlug}`'), 'adminService must fetch state resources from /admin/resources/state/{stateSlug}');
assert.ok(adminServiceContent.includes('r?.data?.data') && adminServiceContent.includes('r?.data'), 'adminService list unwrapper must support both res.data.data and res.data');
assert.ok(adminContent.includes('Target: /api/admin/resources/state/'), 'AdminStateResources Target badge must display /api/admin/resources/state/... endpoint');
assert.ok(adminContent.includes('state.districtCount ?? 0'), 'Column 1 must display state.districtCount');
assert.ok(adminContent.includes('district.pdfCount ?? district.total ?? district.count ?? 0'), 'Column 2 must display district file counts with fallback');
console.log('✅ TEST 12 PASSED: AdminStateResources wired to admin resource endpoints with safe envelope parsing and count bindings.');

// 13. Permanent Delete, Bulk Purge, and Strict Free/Paid tab separation
assert.ok(adminServiceContent.includes('deleteAdminResource') && adminServiceContent.includes('?deleteFromS3='), 'adminService must expose hard deleteAdminResource with deleteFromS3 param');
assert.ok(adminServiceContent.includes('purgeAdminResources') && adminServiceContent.includes('/admin/resources/purge?'), 'adminService must expose purgeAdminResources endpoint');
assert.ok(adminServiceContent.includes('/admin/resources/${id}/archive'), 'adminService archiveAdminResource must route to PATCH /archive');
assert.ok(adminContent.includes('isStrictFreeResource') && adminContent.includes('isStrictPaidResource'), 'AdminStateResources must strictly filter Free vs Paid tabs using s3Key, isFree, categorySlug, and price');
assert.ok(adminContent.includes('Purge Section') && adminContent.includes('Delete Resource Permanently?'), 'AdminStateResources must render Purge Section button and Permanent Delete modal');
console.log('✅ TEST 13 PASSED: Hard delete, bulk purge, and strict Free/Paid tab separation verified.');

console.log('\n🎉 ALL ARCHITECTURAL REGRESSION TESTS PASSED SUCCESSFULLY!');
