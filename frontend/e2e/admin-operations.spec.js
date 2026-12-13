import { expect, test } from '@playwright/test';

const workshop = { id: 31, title: 'Campus Lab', status: 'DRAFT', price: 90000, roomName: 'Lab A',
    totalSlots: 10, remainingSlots: 8, startTime: '2030-06-16T08:00:00', endTime: '2030-06-16T10:00:00' };
const requestId = '0123456789abcdef0123456789abcdef';
const envelope = (content) => ({ content, page: 0, totalElements: content.length, totalPages: content.length ? 1 : 0 });

test('admin sees workshop waitlist totals and refreshes them when an offer expires', async ({ page }) => {
    let expired = false;
    await page.addInitScript(() => {
        localStorage.setItem('access_token', 'fixture-admin');
        localStorage.setItem('role', 'ADMIN');
        localStorage.setItem('user_id', '9');
    });
    await page.route('**/api/v1/**', (route) => {
        const { pathname } = new URL(route.request().url());
        if (pathname.endsWith('/auth/me')) return route.fulfill({ json: { userId: 9, role: 'ADMIN' } });
        if (pathname.endsWith('/admin/workshops')) return route.fulfill({ json: envelope([{ ...workshop, price: 0 }]) });
        if (pathname.endsWith('/admin/workshops/31/waitlist-summary')) {
            return route.fulfill({ json: { waiting: 5, activeOffers: expired ? 0 : 1, acceptedOffers: 2,
                expiredOffers: expired ? 4 : 3 } });
        }
        return route.fulfill({ status: 404 });
    });
    await page.goto('/admin');
    await page.getByRole('button', { name: 'Actions for Campus Lab' }).click();
    await page.getByRole('button', { name: 'Waitlist statistics' }).click();
    await expect(page.getByRole('heading', { name: 'Waitlist statistics' })).toBeVisible();
    const totals = page.getByRole('region', { name: 'Waitlist totals' });
    await expect(totals).toContainText(/Waiting\s*5/);
    await expect(totals).toContainText(/Active offers\s*1/);
    await expect(totals).toContainText(/Accepted offers\s*2/);
    await expect(totals).toContainText(/Expired offers\s*3/);
    expired = true;
    await page.getByRole('button', { name: 'Refresh totals' }).click();
    await expect(totals).toContainText(/Active offers\s*0/);
    await expect(totals).toContainText(/Expired offers\s*4/);
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(page.viewportSize().width);
});

test('admin assigns STAFF, enables pilot access, and approves an offline handoff', async ({ page }) => {
    let assigned = false;
    let required = false;
    let reviewed = false;
    await page.addInitScript(() => {
        localStorage.setItem('access_token', 'fixture-admin');
        localStorage.setItem('role', 'ADMIN');
        localStorage.setItem('user_id', '9');
    });
    await page.route('**/api/v1/**', (route) => {
        const { pathname } = new URL(route.request().url());
        if (pathname.endsWith('/auth/me')) return route.fulfill({ json: { userId: 9, role: 'ADMIN' } });
        if (pathname.endsWith('/notifications/unread-count')) return route.fulfill({ json: { unreadCount: 0 } });
        if (pathname.endsWith('/admin/workshops')) return route.fulfill({ json: envelope([workshop]) });
        if (pathname.endsWith('/staff/candidates')) return route.fulfill({ json: [{ id: 10, name: 'QA Scanner' }] });
        if (pathname.endsWith('/staff')) return route.fulfill({ json: { required, assignments: assigned
            ? [{ staffId: 10, staffName: 'QA Scanner', accountActive: true }] : [] } });
        if (pathname.endsWith('/staff/10')) {
            assigned = true;
            return route.fulfill({ status: 204 });
        }
        if (pathname.endsWith('/staff-policy')) {
            required = route.request().postDataJSON().required;
            return route.fulfill({ status: 204 });
        }
        if (pathname.endsWith('/checkin-handoffs')) return route.fulfill({ json: { content: [
            { id: 7, staffName: 'QA Scanner', status: reviewed ? 'APPROVED' : 'PENDING',
                submittedAt: '2026-06-15T08:00:00+07:00', matchedScans: 2, totalScans: 3 },
        ] } });
        if (pathname.endsWith('/checkin-handoffs/7/decision')) {
            expect(route.request().postDataJSON()).toEqual({ decision: 'APPROVE', reason: 'Checked offline roster' });
            reviewed = true;
            return route.fulfill({ status: 204 });
        }
        return route.fulfill({ status: 404 });
    });
    await page.goto('/admin');
    await page.getByRole('button', { name: 'Actions for Campus Lab' }).click();
    await page.getByRole('button', { name: 'Staffing and handoffs' }).click();
    const staff = page.getByRole('region', { name: 'Staff assignments' });
    await staff.getByLabel('Find STAFF by name').fill('QA Scanner');
    await staff.getByRole('button', { name: 'Search staff' }).click();
    await staff.getByRole('button', { name: 'Assign staff' }).click();
    await expect(staff.getByRole('button', { name: 'Revoke assignment' })).toBeVisible();
    await staff.getByRole('button', { name: 'Require staff assignments' }).click();
    await expect(staff.getByText('Only assigned STAFF', { exact: false })).toBeVisible();
    const handoffs = page.getByRole('region', { name: 'Offline check-in handoffs' });
    await handoffs.getByRole('button', { name: 'Approve handoff' }).click();
    await handoffs.getByLabel('Reason to approve').fill('Checked offline roster');
    await handoffs.getByRole('button', { name: 'Confirm approve' }).click();
    await expect(handoffs.getByText('Handoff #7 · approved')).toBeVisible();
});

test('admin reviews drafts, filters attendance and opens the payment queue for the workshop', async ({ page }) => {
    let status;
    let attendanceFilter;
    let exportFilter;
    let paymentFilter;
    let interrupted = false;
    await page.addInitScript(() => {
        localStorage.setItem('access_token', 'fixture-admin');
        localStorage.setItem('role', 'ADMIN');
        localStorage.setItem('user_id', '9');
    });
    await page.route('**/api/v1/**', (route) => {
        const { pathname, searchParams } = new URL(route.request().url());
        if (pathname.endsWith('/auth/me')) {
            return route.fulfill({ json: { userId: 9, role: 'ADMIN', fullName: 'Test Admin' } });
        }
        if (pathname.endsWith('/notifications/unread-count')) return route.fulfill({ json: { unreadCount: 0 } });
        if (pathname.endsWith('/admin/workshops')) {
            status = searchParams.get('status');
            return route.fulfill({ json: envelope([workshop]) });
        }
        if (pathname.endsWith('/attendances')) {
            attendanceFilter = searchParams.get('checkedIn');
            return route.fulfill({ json: envelope(attendanceFilter === 'false' ? [{ registrationId: 5, fullName: 'Test Student', checkedIn: false }] : []) });
        }
        if (pathname.endsWith('/attendances/export.csv')) {
            exportFilter = searchParams.get('checkedIn');
            return route.fulfill({ contentType: 'text/csv', body: 'Student code,Full name,Check-in status,Checked-in at\r\n' });
        }
        if (pathname.endsWith('/audit-log')) {
            return route.fulfill({ json: { content: [{
                id: 11, actorId: 9, actorName: 'Test Admin', action: 'ATTENDANCE_EXPORTED', targetId: '31',
                requestId, occurredAt: '2026-06-15T08:00:00+07:00', detail: 'rows=1, checkedIn=false',
            }] } });
        }
        if (pathname.endsWith('/admin/payments')) {
            paymentFilter = searchParams.get('workshopId');
            if (!interrupted) {
                interrupted = true;
                return route.fulfill({ status: 503, headers: { 'X-Request-ID': requestId }, json: { message: 'Temporary failure' } });
            }
            return route.fulfill({ json: envelope([{ paymentId: 20, registrationId: 5, workshopTitle: workshop.title,
                amount: 90000, status: 'REFUND_REQUIRED', transactionReference: 'TXN-fixture', issue: 'Confirm refund with the provider' }]) });
        }
        return route.fulfill({ status: 404, json: { message: 'Missing fixture' } });
    });

    await page.goto('/admin');
    await page.getByLabel('Workshop status').selectOption('DRAFT');
    const actions = page.getByRole('button', { name: 'Actions for Campus Lab' });
    await actions.click();
    expect(status).toBe('DRAFT');
    await page.getByRole('button', { name: 'View Attendances' }).click();
    const dialog = page.getByRole('dialog', { name: 'Attendance List' });
    await dialog.getByLabel('Check-in status').selectOption('false');
    await expect(dialog.getByText('Test Student')).toBeVisible();
    expect(attendanceFilter).toBe('false');
    const download = page.waitForEvent('download');
    await dialog.getByRole('button', { name: 'Download filtered CSV' }).click();
    expect((await download).suggestedFilename()).toBe('unihub-attendance-31.csv');
    expect(exportFilter).toBe('false');
    await dialog.getByRole('button', { name: 'Close', exact: true }).first().click();
    await actions.click();
    await page.getByRole('row').getByRole('button', { name: 'Review payments' }).click();
    await expect(page.getByRole('alert')).toContainText(requestId);
    expect(paymentFilter).toBe('31');
    await page.getByRole('button', { name: 'Try again' }).click();
    await expect(page.getByText('Confirm refund with the provider')).toBeVisible();
    await page.goto('/admin');
    await actions.click();
    await page.getByRole('button', { name: 'Activity log' }).click();
    await expect(page.getByRole('heading', { name: 'Attendance CSV exported' })).toBeVisible();
    await expect(page.getByRole('main').getByText(requestId)).toBeVisible();
});

test('admin retries sandbox confirmation with the original key and sees the recorded refund', async ({ page }) => {
    const keys = [];
    let resolved = false;
    await page.addInitScript(() => {
        localStorage.setItem('access_token', 'fixture-admin');
        localStorage.setItem('role', 'ADMIN');
        localStorage.setItem('user_id', '9');
    });
    await page.route('**/api/v1/**', (route) => {
        const { pathname } = new URL(route.request().url());
        if (pathname.endsWith('/auth/me')) return route.fulfill({ json: { userId: 9, role: 'ADMIN', fullName: 'Test Admin' } });
        if (pathname.endsWith('/notifications/unread-count')) return route.fulfill({ json: { unreadCount: 0 } });
        if (pathname.endsWith('/payments/20/refunds')) {
            keys.push(route.request().headers()['idempotency-key']);
            if (keys.length === 1) return route.fulfill({ status: 503, json: { message: 'Unavailable' } });
            resolved = true;
            return route.fulfill({ status: 202, json: { refundId: 'same-id', status: 'SUCCEEDED', refundReference: 'SANDBOX-20' } });
        }
        if (pathname.endsWith('/admin/payments')) return route.fulfill({ json: envelope([{
            paymentId: 20, registrationId: 5, workshopTitle: workshop.title, amount: 90000, status: 'COMPLETED',
            sandboxRefundAvailable: !resolved, refundStatus: resolved ? 'SUCCEEDED' : null,
            refundReference: resolved ? 'SANDBOX-20' : null,
        }]) });
        return route.fulfill({ status: 404, json: { message: 'Missing fixture' } });
    });
    await page.goto('/admin/payments?status=ALL');
    await page.getByRole('button', { name: 'Review sandbox refund' }).click();
    await expect(page.getByText(/Confirm a sandbox refund/)).toContainText(workshop.title);
    await page.getByRole('button', { name: 'Confirm sandbox refund' }).click();
    await expect(page.getByRole('alert')).toContainText('Retry to check the same request');
    await page.getByRole('button', { name: 'Confirm sandbox refund' }).click();
    await expect(page.getByText('SANDBOX-20')).toBeVisible();
    expect(keys[0]).toMatch(/^[a-f0-9-]{36}$/);
    expect(keys).toEqual([keys[0], keys[0]]);
});

test('staff signs in and sees accepted, duplicate and rejected check-ins without access to payments', async ({ page }) => {
    let scans = 0;
    await page.route('**/api/v1/**', async (route) => {
        const { pathname } = new URL(route.request().url());
        if (pathname.endsWith('/auth/login/browser')) {
            expect(route.request().postDataJSON()).toEqual({ email: 'staff@example.test', password: 'fixture-password' });
            return route.fulfill({ json: { accessToken: 'fixture-staff', role: 'STAFF', userId: 7 } });
        }
        if (pathname.endsWith('/auth/me')) return route.fulfill({ json: { userId: 7, role: 'STAFF' } });
        if (pathname.endsWith('/workshops')) return route.fulfill({ json: envelope([{ ...workshop, status: 'PUBLISHED' }]) });
        if (pathname.endsWith('/checkins/sync')) {
            const body = route.request().postDataJSON();
            expect(body.workshopId).toBe(31);
            expect(body.records[0].scannedAt).toMatch(/^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d$/);
            scans++;
            return route.fulfill({ json: { successCount: Number(scans === 1), duplicateCount: Number(scans === 2), failedCount: Number(scans === 3) } });
        }
        return route.fulfill({ status: 404, json: { message: 'Missing fixture' } });
    });

    await page.goto('/staff/login');
    await expect(page).toHaveURL(/\/login$/);
    await expect(page.getByRole('checkbox')).toHaveCount(0);
    await expect(page.getByRole('link', { name: 'Staff sign in', exact: true })).toHaveCount(0);
    await page.goto('/check-in');
    await expect(page).toHaveURL(/\/login$/);
    await page.getByLabel('Email address').fill('staff@example.test');
    await page.getByLabel('Password', { exact: true }).fill('fixture-password');
    await page.getByRole('button', { name: 'Sign in', exact: true }).click();
    await expect(page).toHaveURL(/\/check-in$/);
    await page.getByRole('button', { name: 'Campus Lab #31' }).click();
    const code = page.getByLabel('Ticket QR code');
    for (const message of ['Check-in recorded.', 'This ticket was already checked in.', 'Ticket rejected.']) {
        await code.fill('QR-fixture');
        await code.press('Enter');
        await expect(page.getByRole('status')).toContainText(message);
        await expect(code).toHaveValue('');
    }
    await page.goto('/admin/payments');
    await expect(page.getByRole('heading', { name: 'Access Denied' })).toBeVisible();
});
