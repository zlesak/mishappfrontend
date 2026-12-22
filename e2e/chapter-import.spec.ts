import {expect, test} from '@playwright/test';
import {deleteFromAdministration} from './content-helpers';
import {
  chapterZip,
  chooseAnyModelForChapter,
  fillByPlaceholder,
  loginAsTeacher,
  uniqueName,
  uploadWithChooser,
  waitForChapterSave,
} from './helpers';
import {moodleZipWithPicture} from './moodle-zip';

test('teacher can import a chapter zip into the chapter editor', async ({page}) => {
  await loginAsTeacher(page);
  await page.goto('/createChapter');
  await expect(page.getByRole('button', {name: 'Nahrát Moodle ZIP'})).toBeVisible();

  await uploadWithChooser(page, 'Nahrát Moodle ZIP', chapterZip);
  await expect(page.getByText('Kapitola byla úspěšně importována')).toBeVisible();
  await expect(page.getByRole('heading', {name: 'Vývoj koncového mozku'})).toBeVisible();
  await expect(page.getByText('Koncový mozek – telencephalon.')).toBeVisible();
  await expect(page.getByRole('button', {name: 'Vytvořit kapitolu'})).toBeVisible();
});

/**
 * Saving sends the whole chapter in one Vaadin request. Over Vaadin's own default of 10 Mi characters
 * the request was refused before the application saw it: the author pressed save and nothing happened.
 */
test('teacher can save an imported chapter larger than ten megabytes', async ({page}) => {
  const chapterName = uniqueName('E2E Velká kapitola');
  await loginAsTeacher(page);
  await page.goto('/createChapter');
  await fillByPlaceholder(page, 'Název', chapterName);

  const chooserPromise = page.waitForEvent('filechooser');
  await page.getByRole('button', {name: 'Nahrát Moodle ZIP'}).click();
  await (await chooserPromise).setFiles({
    name: 'velka-kapitola.zip',
    mimeType: 'application/zip',
    // 9 MB of picture is 12 MB as base64, which still fits a MongoDB document (16 MB).
    buffer: moodleZipWithPicture('Velká kapitola', 9_000_000),
  });
  await expect(page.getByText('Kapitola byla úspěšně importována')).toBeVisible();
  await expect(page.locator('img[src^="data:image/png"]')).toBeVisible();
  await chooseAnyModelForChapter(page);

  const largestRequest = page.waitForRequest((request) => (request.postData()?.length ?? 0) > 10 * 1024 * 1024);
  await page.getByRole('button', {name: 'Vytvořit kapitolu'}).click();
  await largestRequest;
  expect(await waitForChapterSave(page)).toBe(true);
  await expect(page.getByRole('heading', {name: chapterName, level: 1})).toBeVisible();

  await deleteFromAdministration(page, 'Kapitoly', chapterName);
  await expect(page.getByText('Kapitola byla úspěšně smazána')).toBeVisible();
});
