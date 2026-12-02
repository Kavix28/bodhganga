/**
 * Admin service — all API calls for admin dashboard data.
 * Uses the shared axios instance from api.js.
 */
import api from './api';

/**
 * Get full admin dashboard metrics from live database.
 * Returns: totalUsers, revenueLifetime, statesPublished, etc.
 */
export const getAdminMetrics = () =>
    api.get('/dashboard/admin-stats').then(r => r?.data || {});

/**
 * Get time-series revenue data for Recharts.
 * @param {string} period  'today' | '7d' | '30d' | '90d' | 'lifetime'
 */
export const getRevenueChart = (period = '30d') =>
    api.get(`/dashboard/revenue?period=${period}`).then(r => r?.data || {});

/**
 * Get content breakdown (PDFs, videos, courses).
 */
export const getContentStats = () =>
    api.get('/dashboard/content').then(r => r?.data || {});

/**
 * Get S3 storage analytics (graceful fallback if no permission).
 */
export const getStorageStats = () =>
    api.get('/dashboard/storage').then(r => r?.data || { available: false });

/**
 * Get real-time platform activity feed from database.
 */
export const getLiveActivity = () =>
    api.get('/dashboard/live-activity').then(r => r?.data || []);

/**
 * Get state-by-state regional user analytics.
 */
export const getRegionalAnalytics = () =>
    api.get('/dashboard/analytics/regional').then(r => r?.data || []);


/**
 * Get admin order list with optional filters.
 * @param {number} page
 * @param {number} size
 * @param {string} status  'ALL' | 'SUCCESS' | 'FAILED' | 'PENDING' | 'REFUNDED'
 * @param {string} search  search string
 */
export const getAdminOrders = (page = 0, size = 25, status = 'ALL', search = '') => {
    const params = new URLSearchParams({ page, size });
    if (status && status !== 'ALL') params.append('status', status);
    if (search) params.append('search', search);
    return api.get(`/admin/orders?${params.toString()}`).then(r => r?.data || { orders: [], total: 0 });
};

/**
 * Refund an order by orderId (Razorpay refund).
 * @param {string} orderId  Razorpay order ID (e.g. order_xxx)
 */
export const refundOrder = (orderId) =>
    api.post(`/admin/orders/${orderId}/refund`).then(r => r?.data || {});

/**
 * ── ADMIN STATE RESOURCES API METHODS ──────────────────────────────────────
 */

const unwrapList = (r) =>
    Array.isArray(r) ? r : (Array.isArray(r?.data?.data) ? r.data.data : (Array.isArray(r?.data) ? r.data : []));

/**
 * Get all available states from canonical master data enriched with product counts.
 */
export const getAvailableStates = () =>
    api.get('/states/available').then(unwrapList);

/**
 * Get canonical districts for a given state enriched with published product counts.
 */
export const getDistricts = (stateSlug) =>
    api.get(`/states/${stateSlug}/districts`).then(unwrapList);

/**
 * Get canonical districts for a given state enriched with all active (published + unpublished) counts for admin.
 */
export const getAdminDistricts = (stateSlug) =>
    api.get(`/admin/resources/state/${stateSlug}/districts`).then(unwrapList);

/**
 * Get all active (non-archived) state-level resources for admin management.
 */
export const getStateResources = (stateSlug) =>
    api.get(`/admin/resources/state/${stateSlug}`).then(unwrapList);

/**
 * Get all active (non-archived) products for a state & district for admin management.
 */
export const getDistrictResources = (stateSlug, districtSlug, tier) =>
    api.get(`/admin/resources/state/${stateSlug}/district/${districtSlug}${tier ? `?tier=${encodeURIComponent(tier)}` : ''}`).then(unwrapList);

/**
 * Upload a state resource (admin multipart upload supporting PDF, Image, Audio, Video).
 */
export const uploadAdminResource = (formData, options = {}) =>
    api.post('/admin/resources/upload', formData, {
        headers: {
            'Content-Type': 'multipart/form-data',
        },
        timeout: 600000, // 10 minutes for file upload requests
        signal: options.signal,
        onUploadProgress: options.onUploadProgress,
    });

/**
 * Update publication status of a resource (publish = true / false).
 */
export const updateAdminResourceStatus = (id, publish) =>
    api.patch(`/admin/resources/${id}/status`, { publish });

/**
 * Soft-delete / archive a resource.
 */
export const archiveAdminResource = (id) =>
    api.patch(`/admin/resources/${id}/archive`);

/**
 * Permanently delete a resource from MongoDB and unreferenced S3 key.
 */
export const deleteAdminResource = (id, deleteFromS3 = true) =>
    api.delete(`/admin/resources/${id}?deleteFromS3=${Boolean(deleteFromS3)}`);

/**
 * Purge resources for a scope/state/district/tier from MongoDB and unreferenced S3 keys.
 */
export const purgeAdminResources = ({ scope = 'DISTRICT', stateSlug, districtSlug, tier = 'ALL', category, deleteFromS3 = true }) => {
    const params = new URLSearchParams({
        scope,
        stateSlug,
        tier: tier || 'ALL',
        deleteFromS3: String(Boolean(deleteFromS3)),
    });
    if (districtSlug) params.append('districtSlug', districtSlug);
    if (category && category !== 'ALL') params.append('category', category);
    return api.delete(`/admin/resources/purge?${params.toString()}`);
};
