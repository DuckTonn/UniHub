import { expect, test } from '@playwright/test';

test('shows validity and revocation on the public verification page', async ({ page }) => {
    const code = '7d2b4a63-c615-4c5b-9b3f-3a3bba63ae81';
    let status = 'VALID';
    await page.route(`**/api/v1/certificates/verify/${code}`, (route) => {
        expect(route.request().headers().authorization).toBeUndefined();
        return route.fulfill({ json: {
            status, workshopTitle: 'Kỹ năng nghiên cứu', issuer: 'UniHub', issuedOn: '2026-06-14',
        } });
    });
    await page.goto(`/certificates/verify/${code}`);
    await expect(page.getByRole('status')).toHaveText('Certificate valid');
    await expect(page.getByText('Kỹ năng nghiên cứu')).toBeVisible();
    status = 'REVOKED';
    await page.reload();
    await expect(page.getByRole('status')).toHaveText('Certificate revoked');
});
