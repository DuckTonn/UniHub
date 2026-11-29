import axiosClient from '../api/axiosClient';

const authService = {
    studentRegister(data) {
        return axiosClient.post('/auth/register/student', data);
    },

    adminStaffRegister(data) {
        return axiosClient.post('/auth/register/admin-staff', data);
    },

    login(data) {
        return axiosClient.post('/auth/login/browser', data);
    },

    requestPasswordReset(email) {
        return axiosClient.post('/auth/password-reset/request', { email }, { skipAuth: true });
    },

    resetPassword(token, password) {
        return axiosClient.post('/auth/password-reset/confirm', { token, password }, { skipAuth: true });
    },

    refreshToken(refreshToken) {
        return axiosClient.post('/auth/refresh', { refreshToken });
    },

    getCurrentUserProfile() {
        return axiosClient.get('/auth/me');
    },
};

export default authService;
