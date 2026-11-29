import axiosClient from '../api/axiosClient';

const registration = (id) => `/me/registrations/${id}`;
const adminWorkshop = (id) => `/admin/workshops/${id}`;

export const workshopFollowupService = {
    get: (id) => axiosClient.get(`${registration(id)}/followup`),
    submit: (id, feedback) => axiosClient.put(`${registration(id)}/feedback`, feedback),
    certificate: (id) => axiosClient.get(`${registration(id)}/certificate`, { responseType: 'blob' }),
    verify: (code, signal) => axiosClient.get(`/certificates/verify/${encodeURIComponent(code)}`, { skipAuth: true, signal }),
    summary: (id) => axiosClient.get(`${adminWorkshop(id)}/feedback-summary`),
    certificates: (id, after) => axiosClient.get(`${adminWorkshop(id)}/certificates`, { params: { after } }),
    issue: (id) => axiosClient.post(`${adminWorkshop(id)}/certificates/issue`),
    revoke: (id, registrationId, reason) => axiosClient.post(
        `${adminWorkshop(id)}/certificates/${registrationId}/revoke`, { reason },
    ),
};
