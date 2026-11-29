import axiosClient from '../api/axiosClient';

const WORKSHOP_API = '/workshops';
const DEFAULT_PAGE_SIZE = 12;

const workshopService = {
  /**
   * Fetch paginated published workshops.
   * Returns { content, page, size, totalElements, totalPages, last }
   */
  getAll: async (page = 0, size = DEFAULT_PAGE_SIZE, filters = {}) => {
    const response = await axiosClient.get(WORKSHOP_API, {
      params: { page, size, ...filters },
    });
    return response;
  },

  /**
   * Fetch a single workshop by ID
   */
  getById: async (workshopId) => {
    const response = await axiosClient.get(`${WORKSHOP_API}/${workshopId}`);
    return response;
  },

  getSaved: (page, size) => axiosClient.get('/me/saved-workshops', { params: { page, size } }),
  setSaved: (workshopId, saved) => axiosClient.request({
    url: `/me/saved-workshops/${workshopId}`, method: saved ? 'PUT' : 'DELETE',
  }),
  getUpcoming: (page, size) => axiosClient.get('/me/registrations/upcoming', { params: { page, size } }),
  getCalendar: (id) => axiosClient.get(`/me/registrations/${id}/calendar.ics`, { responseType: 'blob' }),
  getWaitlist: (page, size) => axiosClient.get('/me/workshop-waitlist', { params: { page, size } }),
  getWaitlistEntry: (id) => axiosClient.get(`${WORKSHOP_API}/${id}/waitlist/me`),
  joinWaitlist: (id) => axiosClient.put(`${WORKSHOP_API}/${id}/waitlist/me`),
  leaveWaitlist: (id) => axiosClient.delete(`${WORKSHOP_API}/${id}/waitlist/me`),
  acceptWaitlistOffer: (id, offerId) => axiosClient.post(`${WORKSHOP_API}/${id}/waitlist/offers/${offerId}/accept`),
  withdrawFreeRegistration: (id) => axiosClient.delete(`/me/registrations/${id}/free-booking`),

  /**
   * Get paginated registrations for the current user.
   * Returns { content, page, size, totalElements, totalPages, last }
   */
  getUserWorkshops: async (page = 0, size = DEFAULT_PAGE_SIZE) => {
    const response = await axiosClient.get(`${WORKSHOP_API}/my-workshops`, {
      params: { page, size },
    });
    return response;
  },
};

export default workshopService;
