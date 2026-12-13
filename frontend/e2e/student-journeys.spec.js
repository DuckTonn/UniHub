import { expect } from '@playwright/test';
import { student, test } from './studentApi.js';

async function fillLogin(page, password = student.password) {
    await page.getByLabel('Email address', { exact: true }).fill(student.email);
    await page.getByLabel('Password', { exact: true }).fill(password);
}

async function signInTo(page, path) {
    await page.goto(path);
    await fillLogin(page);
    await page.getByRole('button', { name: 'Sign in', exact: true }).click();
    await expect(page).toHaveURL(new RegExp(`${path}$`));
}

test('rejects the wrong password and returns to the requested workshop page', async ({ page, studentApi }) => {
    await page.goto('/workshops?page=1#catalog');
    await fillLogin(page, 'wrong-password');
    const password = page.getByLabel('Password', { exact: true });
    await page.getByRole('button', { name: 'Show password', exact: true }).click();
    await expect(password).toHaveAttribute('type', 'text');
    await page.getByRole('button', { name: 'Hide password', exact: true }).click();
    await expect(password).toHaveAttribute('type', 'password');

    await page.getByRole('button', { name: 'Sign in', exact: true }).click();
    await expect(page.getByRole('alert')).toHaveText('Invalid email or password.');
    await expect(page.getByLabel('Email address')).toHaveValue(student.email);
    await password.fill(student.password);
    await page.getByRole('button', { name: 'Sign in', exact: true }).click();
    await expect(page).toHaveURL(/\/workshops\?page=1#catalog$/);
    await expect(page.getByRole('heading', { name: 'Workshop catalog' })).toBeVisible();
    expect(studentApi.logins).toEqual([student.email, student.email]);
});

test('registers for a free workshop and reopens its check-in QR', async ({ page, studentApi }) => {
    await signInTo(page, '/workshops');
    await page.getByRole('button', { name: 'View details for Design Thinking Studio' }).click();
    const detail = page.getByRole('dialog', { name: 'Design Thinking Studio' });
    await expect(detail.getByText('Innovation Lab')).toBeVisible();
    await detail.getByRole('button', { name: 'Register', exact: true }).click();
    const confirmation = page.getByRole('dialog', { name: 'Registration confirmed' });
    await expect(confirmation.getByRole('img', { name: 'Workshop check-in QR code' })).toBeVisible();
    await confirmation.getByRole('button', { name: 'Done' }).click();
    expect(studentApi.registrations).toEqual([1]);

    await page.getByRole('main').getByRole('link', { name: 'My registrations' }).click();
    const opener = page.getByRole('button', { name: 'Show QR code for Design Thinking Studio' });
    await opener.click();
    const ticket = page.getByRole('dialog', { name: 'Check-in ticket' });
    const qr = ticket.getByRole('img', { name: 'Workshop check-in QR code' });
    await expect(qr).toBeVisible();
    expect(await qr.evaluate((element) => element.tagName.toLowerCase())).toBe('svg');
    await ticket.getByRole('button', { name: 'Done' }).press('Escape');
    await expect(ticket).toBeHidden();
    await expect(opener).toBeFocused();
});

test('saves a workshop after retry and can remove it from the saved view', async ({ page, studentApi }) => {
    studentApi.failSaveOnce = true;
    await signInTo(page, '/workshops');
    const save = page.getByRole('button', { name: 'Save workshop Design Thinking Studio' });
    await save.click();
    await expect(page.getByRole('alert')).toContainText('Could not save yet');
    await expect(save).toHaveAttribute('aria-pressed', 'false');
    await save.click();
    await expect(save).toHaveAttribute('aria-pressed', 'true');
    await page.getByRole('link', { name: 'Saved workshops' }).click();
    await page.reload();
    await expect(page.getByRole('heading', { name: 'Design Thinking Studio' })).toBeVisible();
    await expect(page.getByText('8 seats left', { exact: true })).toBeVisible();
    await save.click();
    await expect(page.getByText('Save a workshop from the catalog to find it here.')).toBeVisible();
});

test('opens an upcoming ticket and downloads its calendar while cancelled tickets stay hidden', async ({ page, studentApi }) => {
    studentApi.prepareUpcoming();
    await signInTo(page, '/registration-history');
    await page.getByRole('link', { name: 'Upcoming' }).click();
    await expect(page.getByRole('heading', { name: 'Upcoming workshops' })).toBeVisible();
    const confirmed = page.getByRole('listitem').filter({ hasText: 'Design Thinking Studio' });
    await expect(confirmed.getByText('Innovation Lab')).toBeVisible();
    await confirmed.getByRole('button', { name: 'Show QR code for Design Thinking Studio' }).click();
    await expect(page.getByRole('img', { name: 'Workshop check-in QR code' })).toBeVisible();
    await page.getByRole('button', { name: 'Done' }).click();
    const downloading = page.waitForEvent('download');
    await confirmed.getByRole('button', { name: 'Download .ics' }).click();
    expect((await downloading).suggestedFilename()).toBe('unihub-workshop-1.ics');
    const cancelled = page.getByRole('listitem').filter({ hasText: 'Research Methods' });
    await expect(cancelled.getByText('Cancelled', { exact: true })).toBeVisible();
    await expect(cancelled.getByRole('button')).toHaveCount(0);
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(page.viewportSize().width);
});

test('completes a pending demo payment with its original booking key', async ({ page, studentApi }) => {
    await signInTo(page, '/registration-history');
    const pending = page.getByRole('region', { name: 'Awaiting payment' });
    await expect(pending.getByText('Payment pending', { exact: true })).toBeVisible();
    await pending.getByRole('button', { name: 'Pay now', exact: true }).click();
    await page.locator('form').getByRole('button', { name: 'Pay Now', exact: true }).click();
    const ticket = page.getByRole('dialog', { name: 'Check-in ticket' });
    await expect(ticket.getByRole('img', { name: 'Workshop check-in QR code' })).toBeVisible();
    expect(studentApi.payments).toEqual(['e2e-hold-2']);
    await ticket.getByRole('button', { name: 'Done' }).click();
    await expect(page.getByRole('region', { name: 'Booking history' }).getByText('Confirmed', { exact: true })).toBeVisible();
    await expect(pending).toBeHidden();
});

test('joins a full workshop waitlist, accepts an offer, and cancels the free booking', async ({ page, studentApi }) => {
    await signInTo(page, '/workshops');
    await page.getByRole('button', { name: 'View details for Research Methods' }).click();
    const detail = page.getByRole('dialog', { name: 'Research Methods' });
    await detail.getByRole('button', { name: 'Join waitlist' }).click();
    await expect(detail.getByText('You’re on the waitlist.', { exact: false })).toBeVisible();
    await detail.getByRole('link', { name: 'My waitlist' }).click();
    await expect(page.getByText('Waiting for a seat')).toBeVisible();

    studentApi.offerSeat();
    await page.getByRole('button', { name: 'Refresh offers' }).click();
    await expect(page.getByText('Seat reserved')).toBeVisible();
    await expect(page.locator('time')).toHaveAttribute('datetime', '2026-06-15T08:15:00Z');
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(page.viewportSize().width);
    await page.getByRole('button', { name: 'Accept seat' }).click();
    await expect(page.getByRole('status').filter({ hasText: 'Seat confirmed' })).toBeVisible();
    await page.getByRole('link', { name: 'Open my tickets' }).click();
    await page.getByRole('button', { name: 'Show QR code for Research Methods' }).click();
    await expect(page.getByRole('img', { name: 'Workshop check-in QR code' })).toBeVisible();
    await page.getByRole('button', { name: 'Done' }).click();
    await page.getByRole('button', { name: 'Cancel booking' }).click();
    await page.getByRole('button', { name: 'Confirm cancellation' }).click();
    await expect(page.getByText('You have no confirmed workshops coming up.')).toBeVisible();
});

test('counts down a seat offer and disables acceptance while refreshing its expired status', async ({ page, studentApi }) => {
    studentApi.offerSeat('2026-06-15T08:01:05Z');
    await signInTo(page, '/registration-history/waitlist');
    const accept = page.getByRole('button', { name: 'Accept seat' });
    await expect(accept).toBeEnabled();
    await expect(page.getByRole('timer')).toHaveText('1:05 remaining');

    await page.clock.setFixedTime(new Date('2026-06-15T08:01:04Z'));
    await expect(page.getByRole('timer')).toHaveText('0:01 remaining');

    const readsBeforeExpiry = studentApi.waitlistReads;
    let finishRefresh;
    const refresh = new Promise((resolve) => { finishRefresh = resolve; });
    studentApi.beforeWaitlistResponse = () => refresh;
    studentApi.expireSeat();
    try {
        await page.clock.setFixedTime(new Date('2026-06-15T08:01:05Z'));
        await expect(accept).toBeDisabled();
        await expect.poll(() => studentApi.waitlistReads).toBe(readsBeforeExpiry + 1);
        await expect(page.getByText('Offer expired', { exact: true })).toBeVisible();
    } finally {
        finishRefresh();
        studentApi.beforeWaitlistResponse = undefined;
    }

    await expect(accept).toHaveCount(0);
    await expect(page.getByText('Offer expired', { exact: true })).toBeVisible();
});

test('saves workshop feedback from booking history and downloads the attendance certificate', async ({ page, studentApi }) => {
    studentApi.prepareFollowup();
    await signInTo(page, '/registration-history');
    await page.getByRole('link', { name: 'Feedback and certificate' }).click();
    const feedback = page.getByRole('region', { name: 'Workshop feedback' });
    await feedback.getByLabel('How satisfied were you?').selectOption('5');
    await feedback.getByLabel('How useful was the content?').selectOption('4');
    await feedback.getByLabel('Comments (optional)').fill('Cảm ơn!');
    await feedback.getByRole('button', { name: 'Save feedback' }).click();
    await expect(feedback.getByRole('status')).toHaveText('Feedback saved.');
    await page.reload();
    await expect(feedback.getByLabel('Comments (optional)')).toHaveValue('Cảm ơn!');
    const download = page.waitForEvent('download');
    await page.getByRole('button', { name: 'Download certificate (PDF)' }).click();
    expect((await download).suggestedFilename()).toBe('unihub-certificate-3.pdf');
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(page.viewportSize().width);
});

test('opens hosted sandbox checkout and waits for the server to release the QR', async ({ page, studentApi }) => {
    studentApi.hostedCheckout = true;
    await page.route('https://checkout.stripe.com/**', (route) => route.fulfill({
        status: 302, headers: { location: 'http://127.0.0.1:4178/registration-history?checkout=return' },
    }));
    await signInTo(page, '/registration-history');
    await page.getByRole('region', { name: 'Awaiting payment' }).getByRole('button', { name: 'Pay now' }).click();
    await page.locator('form').getByRole('button', { name: 'Pay Now', exact: true }).click();
    await expect(page).toHaveURL(/\/registration-history\?checkout=return$/);
    await expect(page.getByText(/verified payment result/)).toBeVisible();
    await expect(page.getByRole('button', { name: /Show QR code/ })).toHaveCount(0);
    expect(studentApi.payments).toEqual(['e2e-hold-2']);
    studentApi.verifyHostedPayment();
    await page.getByRole('button', { name: 'Refresh registration status' }).click();
    await page.getByRole('button', { name: 'Show QR code for Mobile App Prototyping' }).click();
    await expect(page.getByRole('img', { name: 'Workshop check-in QR code' })).toBeVisible();
});

test('updates unread status only after a successful save and keeps it after reload', async ({ page, studentApi }) => {
    await signInTo(page, '/notifications');
    await expect(page.getByText('1 unread on this page', { exact: true })).toBeVisible();
    expect(studentApi.read).toEqual([]);
    const notice = page.getByRole('button', { name: /Workshop room updated/ });
    await notice.press('Enter');
    await expect(notice).toHaveAttribute('aria-expanded', 'true');
    await expect(page.getByText('Innovation Lab', { exact: true })).toBeVisible();
    await expect(page.getByRole('alert')).toContainText('Couldn’t save the read status.');
    await expect(page.getByText('1 unread on this page', { exact: true })).toBeVisible();
    await page.getByRole('button', { name: 'Try again', exact: true }).click();
    await expect(page.getByText('0 unread on this page', { exact: true })).toBeVisible();
    expect(studentApi.read).toEqual([7, 7]);
    await page.reload();
    await expect(page.getByText('0 unread on this page', { exact: true })).toBeVisible();
    await expect(notice).toHaveAttribute('aria-expanded', 'false');
});

test('keeps student screens within the viewport with keyboard focus and reduced motion', async ({ page, studentApi }) => {
    await page.emulateMedia({ reducedMotion: 'reduce' });
    await page.goto('/login');
    await expect(page.getByRole('heading', { name: 'Welcome back' })).toBeVisible();
    expect(await page.locator('.auth-content').evaluate((element) => getComputedStyle(element).animationName)).toBe('none');
    await page.getByRole('link', { name: 'UniHub sign in' }).press('Tab');
    const email = page.getByLabel('Email address', { exact: true });
    await expect(email).toBeFocused();
    await expect(email).toHaveCSS('outline-style', 'solid');

    await fillLogin(page);
    await page.getByRole('button', { name: 'Sign in', exact: true }).click();
    await expect(page.getByRole('heading', { name: 'Welcome, Alex' })).toBeVisible();
    expect(studentApi.logins).toEqual([student.email]);
    for (const [path, heading, readyText] of [
        ['/', 'Welcome, Alex', 'Design Thinking Studio'],
        ['/workshops', 'Explore workshops', 'Design Thinking Studio'],
        ['/registration-history', 'My registrations', 'Payment pending'],
        ['/profile', 'My profile', student.email],
        ['/notifications', 'Notifications', 'Workshop room updated'],
    ]) {
        await page.goto(path);
        await expect(page.getByRole('heading', { name: heading, exact: true })).toBeVisible();
        await expect(page.getByRole('main').getByText(readyText, { exact: true })).toBeVisible();
        await expect.poll(() => page.evaluate(() =>
            document.documentElement.scrollWidth <= document.documentElement.clientWidth
        ), { message: `${path} must not overflow horizontally` }).toBe(true);

        if (path === '/workshops') {
            const details = page.getByRole('button', { name: 'View details for Design Thinking Studio' });
            await details.press('Enter');
            const dialog = page.getByRole('dialog', { name: 'Design Thinking Studio' });
            await expect(dialog).toHaveCSS('animation-name', 'none');
            await dialog.getByRole('button', { name: 'Close' }).press('Escape');
            await expect(details).toBeFocused();
        }
    }
    await page.getByRole('button', { name: /Workshop room updated/ }).press('Enter');
    const inboxDetail = page.locator('.inbox-detail:not([hidden])');
    await expect(inboxDetail.getByText('Innovation Lab', { exact: true })).toBeVisible();
    await expect(inboxDetail).toHaveCSS('animation-name', 'none');
});

test('applies catalog filters through the URL and resets pagination', async ({ page, studentApi }) => {
    await signInTo(page, '/workshops');
    expect(studentApi.logins).toEqual([student.email]);
    await page.getByTitle('Next page').click();
    await expect(page).toHaveURL(/page=1$/);
    await expect(page.getByRole('heading', { name: 'Campus workshop 13' })).toBeVisible();

    await page.getByRole('searchbox', { name: 'Search by name or speaker' }).fill('Casey Nguyen');
    if (page.viewportSize().width < 960) {
        await expect(page.getByLabel('From date')).toBeHidden();
        await page.getByText('More filters', { exact: true }).click();
    }
    await page.getByLabel('From date').fill('2026-06-16');
    await page.getByLabel('To date').fill('2026-06-16');
    await page.getByRole('combobox', { name: 'Fee', exact: true }).selectOption('PAID');
    await page.getByRole('checkbox', { name: 'Only with seats available' }).check();
    await page.getByRole('button', { name: 'Apply filters' }).click();
    await expect(page.getByRole('heading', { name: 'Mobile App Prototyping' })).toBeVisible();
    await expect(page.getByRole('heading', { name: 'Design Thinking Studio' })).toHaveCount(0);
    const params = new URL(page.url()).searchParams;
    expect(Object.fromEntries(params)).toEqual({
        q: 'Casey Nguyen', from: '2026-06-16', to: '2026-06-16', fee: 'PAID', seatsAvailable: 'true',
    });
    await page.reload();
    await expect(page.getByRole('heading', { name: 'Mobile App Prototyping' })).toBeVisible();
    await expect(page.getByText('More filters (4 active)', { exact: true })).toBeVisible();
    await expect(page.getByRole('combobox', { name: 'Fee', exact: true })).toHaveValue('PAID');
    await page.goBack();
    await expect(page).toHaveURL(/page=1$/);
    await expect(page.getByRole('heading', { name: 'Campus workshop 13' })).toBeVisible();
    await page.getByRole('button', { name: 'Clear filters' }).click();
    await expect(page).toHaveURL(/\/workshops$/);
});

test('filters unread notices on the server and refreshes the navigation badge', async ({ page, studentApi }) => {
    await signInTo(page, '/notifications');
    await expect(page.getByRole('link', { name: 'Notifications, 1 unread' })).toBeVisible();
    await page.getByRole('button', { name: 'Unread only' }).click();
    await expect(page).toHaveURL(/\?view=unread$/);
    const notice = page.getByRole('button', { name: /Workshop room updated/ });
    await notice.click();
    await expect(page.getByRole('button', { name: /Welcome to UniHub/ })).toHaveCount(0);
    await page.getByRole('button', { name: 'Try again', exact: true }).click();
    await expect(page.getByRole('link', { name: 'Notifications, 0 unread' })).toBeVisible();
    await expect(page.getByText('Innovation Lab', { exact: true })).toBeVisible();
    await notice.click();
    await expect(page.getByText('No unread notifications.', { exact: true })).toBeVisible();
    expect(studentApi.read).toEqual([7, 7]);
    await page.getByRole('button', { name: 'All notifications' }).click();
    await expect(notice.getByText('Read', { exact: true })).toBeVisible();
});
