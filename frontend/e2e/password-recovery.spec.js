import { expect, test } from '@playwright/test';

test('requests a reset without account details and uses the link fragment once', async ({ page }) => {
    const token = 'R'.repeat(43);
    let requestedEmail;
    let submitted;
    await page.route('**/api/v1/auth/password-reset/**', (route) => {
        if (route.request().url().endsWith('/request')) {
            requestedEmail = route.request().postDataJSON().email;
            return route.fulfill({ status: 202 });
        }
        submitted = route.request().postDataJSON();
        return route.fulfill({ status: 204 });
    });
    await page.goto('/login');
    await page.getByRole('link', { name: 'Forgot password?' }).click();
    const recovery = page.getByRole('region', { name: 'Forgot your password?' });
    await recovery.getByLabel('Email address').fill('recovery@example.test');
    await recovery.getByRole('button', { name: 'Send reset link' }).click();
    await expect(recovery.getByRole('status')).toContainText('If the address matches an active account');
    expect(requestedEmail).toBe('recovery@example.test');

    await page.goto(`/reset-password#token=${token}`);
    await expect(page).toHaveURL(/\/reset-password$/);
    await page.getByLabel('New password', { exact: true }).fill('New QA passphrase 99!');
    await page.getByLabel('Confirm new password').fill('Wrong QA passphrase!');
    await page.getByRole('button', { name: 'Update password' }).click();
    await expect(page.getByRole('alert')).toContainText('The passwords do not match');
    expect(submitted).toBeUndefined();
    await page.getByLabel('Confirm new password').fill('New QA passphrase 99!');
    await page.getByRole('button', { name: 'Update password' }).click();
    await expect(page.getByRole('status')).toContainText('Password updated');
    expect(submitted).toEqual({ token, password: 'New QA passphrase 99!' });
});
