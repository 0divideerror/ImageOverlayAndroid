import assert from 'node:assert/strict';
import { test } from '@e2e-dev/mobile';
import { expect } from 'e2e';
import { editing, pickerBack, relaunch, seed, state, waitState } from '../support';

/** IMG-01: Cancelling the real document picker must preserve an existing selection. */
test('IMG-01 cancelling the document picker preserves current edits', async ({ app, screen }) => {
  seed('edited');
  await app.open();
  await expect(screen.getByText('Image selected')).toBeVisible();
  const before = state();
  await screen.getByText('Change image').tap();
  // Multiple-image selection now uses an action menu before opening the system picker.
  await expect(screen.getByText('Image actions', { exact: true })).toBeVisible();
  await screen.getByText('Change image', { exact: true }).tap();
  await waitState('system document picker opened', s => /documentsui/i.test(s.foreground));
  // Verify actual system Back navigation through the dedicated emulator shell.
  pickerBack();
  await waitState('editor resumed after picker cancellation', s => /MainActivity/.test(s.foreground));
  await expect(screen.getByText('Image selected')).toBeVisible();
  assert.deepEqual(editing(state()), editing(before));
});

/** IMG-01: The empty preview opens the picker; cancellation cannot create a selection. */
test('IMG-01 empty preview opens the picker and cancellation stays empty', async ({ app, screen }) => {
  seed('empty');
  await app.open();
  await expect(screen.getByLabel('Tap to select an image')).toBeVisible();
  await screen.getByLabel('Tap to select an image').tap();
  await waitState('system document picker opened', s => /documentsui/i.test(s.foreground));
  pickerBack();
  await waitState('editor resumed after picker cancellation', s => /MainActivity/.test(s.foreground));
  await expect(screen.getByLabel('Tap to select an image')).toBeVisible();
  await expect(screen.getByTestId(/overlay_toggle_top$/)).toBeDisabled();
  assert.equal(state().uri, null);
});

/** EDIT-01/02/03: Zoom is transient; crop reset and page editing change only the intended settings. */
test('EDIT-01 EDIT-02 EDIT-03 zoom preserves crop and pages and reset is non-destructive', async ({ app, screen }) => {
  seed('edited');
  await app.open();
  await expect(screen.getByText('Image selected')).toBeVisible();
  const before = state();
  await screen.getByLabel('Zoom in').tap();
  await expect(screen.getByText('Zoom 150%')).toBeVisible();
  assert.deepEqual(editing(state()), editing(before));
  await screen.getByText('Fit image').tap();
  await expect(screen.getByText('Zoom 100%')).toBeVisible();
  await screen.getByLabel('Reset crop').tap();
  await waitState('crop reset preserves page layout', s => s.crop.every(v => v === 0) && s.cuts === before.cuts && s.overlap === 20);
  await screen.getByLabel('Increase page count').tap();
  await expect(screen.getByText('3 pages')).toBeVisible();
  await waitState('three pages preserve overlap and reset page index', s => s.cuts.split(',').length === 2 && s.index === 0 && s.overlap === 20);
  await screen.getByLabel('Decrease page count').tap();
  await expect(screen.getByText('2 pages')).toBeVisible();
  await waitState('two pages restored', s => s.cuts === '0.5');
  assert.equal(state().sourceExists, true);
});

/** OVL-01/02/06: Display is explicit; restart never automatically displays the selected image. */
test('OVL-01 OVL-02 OVL-06 display starts stops and does not restart automatically', async ({ app, screen }) => {
  seed();
  await app.open();
  await expect(screen.getByText('Image selected')).toBeVisible();
  assert.equal(state().running, false);
  const toggle = screen.getByTestId(/overlay_toggle_top$/);
  await toggle.tap();
  await waitState('overlay service starts', s => s.running);
  await expect(screen.getByText('Overlay is visible')).toBeVisible();
  await toggle.tap();
  await waitState('overlay service stops', s => !s.running);
  await expect(toggle).toBeEnabled();
  relaunch();
  await expect(screen.getByText('Image selected')).toBeVisible();
  assert.equal(state().running, false);
  assert.ok(state().uri);
});

/** IMG-04: Clearing a selected image must leave display stopped and preserve its original and saved sets. */
test('IMG-04 clearing a selected image preserves its original and saved set', async ({ app, screen }) => {
  seed('saved');
  await app.open();
  await expect(screen.getByText('Image selected')).toBeVisible();
  const before = state();
  await screen.getByLabel('Clear selection').tap();
  await expect(screen.getByLabel('Tap to select an image')).toBeVisible();
  await waitState('selection cleared, source and saved sets retained', s => s.uri === null && !s.running && s.sourceExists);
  assert.deepEqual(state().sets, before.sets);
});

/** OVL-01: Returning without granting Android overlay permission does not launch the service. */
test('OVL-01 returning from overlay permission settings without granting permission keeps display stopped', async ({ app, screen }) => {
  seed('denied');
  await app.open();
  await expect(screen.getByText('Image selected')).toBeVisible();
  await screen.getByTestId(/overlay_toggle_top$/).tap();
  await waitState('Android settings handles permission request', s => /com\.android\.settings/i.test(s.foreground));
  await app.back();
  await expect(screen.getByText('Show overlay').first()).toBeVisible();
  assert.equal(state().running, false);
  assert.ok(state().uri);
});

/** IMG-05 / SEC-IMG-01: Non-image input is rejected safely and never displayed. */
test('IMG-05 SEC-IMG-01 renamed non-image data is rejected without deleting the source', async ({ app, screen }) => {
  seed('invalid');
  await app.open();
  await expect(screen.getByText('Unsupported, invalid, or oversized image. Please select another image.')).toBeVisible();
  await expect(screen.getByTestId(/overlay_toggle_top$/)).toBeDisabled();
  await waitState('invalid data cleared safely', s => s.uri === null && !s.running && s.sourceExists);
});

/** IMG-05: A missing original clears the selected URI instead of displaying a stale image. */
test('IMG-05 a deleted original clears the selection and leaves display stopped', async ({ app, screen }) => {
  seed('missing');
  await app.open();
  await expect(screen.getByText('Image was deleted or could not be read. Please select it again.')).toBeVisible();
  await waitState('missing original cleared safely', s => s.uri === null && !s.running && !s.sourceExists);
});

/** LOC-02: A language change is independent of the stored source and survives process restart. */
test('LOC-02 in-app language selection persists across restart without changing the image', async ({ app, screen }) => {
  seed();
  await app.open();
  await expect(screen.getByText('Image selected')).toBeVisible();
  const before = state();
  await screen.getByLabel('Language / 言語: English').tap();
  await screen.getByText('日本語').tap();
  await expect(screen.getByText('画像を変更')).toBeVisible();
  await waitState('Japanese choice persisted', s => s.language === 'ja');
  relaunch();
  await expect(screen.getByText('画像を変更')).toBeVisible();
  assert.deepEqual(editing(state()), editing(before));
});

/** OVL-05: Touch-through is opt-in, preserves the 100% stored opacity, and persists across restart. */
test('OVL-05 touch-through is opt-in and retains the default opacity across restart', async ({ app, screen }) => {
  seed();
  await app.open();
  await expect(screen.getByText('Image selected')).toBeVisible();
  const before = state();
  assert.equal(before.opacity, 1);
  assert.equal(before.touchThrough, false);
  const toggle = screen.getByText('Touch through', { exact: true });
  await screen.scrollUntilVisible(toggle, { direction: 'down' });
  await toggle.tap();
  await waitState('touch-through enabled without changing requested opacity', s => s.touchThrough && s.opacity === 1);
  relaunch();
  await expect(screen.getByText('Image selected')).toBeVisible();
  assert.equal(state().touchThrough, true);
  await screen.scrollUntilVisible(toggle, { direction: 'down' });
  await toggle.tap();
  await waitState('touch-through disabled again', s => !s.touchThrough && s.opacity === 1);
});

/** INFO-01/02: Localized privacy information and the bundled terms are accessible without editing the selection. */
test('INFO-01 INFO-02 about screen presents privacy and license offline in both languages', async ({ app, screen }) => {
  seed();
  await app.open();
  await expect(screen.getByText('Image selected')).toBeVisible();
  const before = state();
  // The center of the editor is a crop gesture surface, not a scrolling surface.
  // Swipe in the outer vertical padding instead.
  const scrollEditor = async (target: ReturnType<typeof screen.getByText>, up = false) => {
    for (let attempt = 0; attempt < 8 && !(await target.isVisible()); attempt++) {
      await screen.swipe({
        from: { x: '2%', y: up ? '25%' : '80%' },
        to: { x: '2%', y: up ? '80%' : '25%' },
        duration: 450,
      });
    }
    await expect(target).toBeVisible();
  };
  const about = screen.getByText('About ImageOverlay', { exact: true });
  await scrollEditor(about);
  await about.tap();
  await expect(screen.getByText('Privacy and data handling')).toBeVisible();
  const terms = screen.getByText('License and terms', { exact: true });
  await screen.scrollUntilVisible(terms, { direction: 'down' });
  await expect(terms).toBeVisible();
  const full = screen.getByText('Full license (authoritative English text)');
  await screen.scrollUntilVisible(full, { direction: 'down' });
  await expect(full).toBeVisible();
  // The information screen has a fixed back control; wait for the editor before scrolling.
  await screen.getByLabel('Back', { exact: true }).tap();
  await waitState('editor is foreground after leaving About', s => /MainActivity/.test(s.foreground));
  await scrollEditor(screen.getByLabel('Language / 言語: English'), true);
  await screen.getByLabel('Language / 言語: English').tap();
  await screen.getByText('日本語').tap();
  const japanese = screen.getByText('アプリについて', { exact: true });
  await waitState('Japanese locale persisted', s => s.language === 'ja');
  await scrollEditor(japanese);
  await japanese.tap();
  await expect(screen.getByText('プライバシー・データの取り扱い')).toBeVisible();
  const japaneseTerms = screen.getByText('ライセンス・利用条件');
  await screen.scrollUntilVisible(japaneseTerms, { direction: 'down' });
  await expect(japaneseTerms).toBeVisible();
  await screen.getByLabel('戻る', { exact: true }).tap();
  await waitState('editor is foreground after leaving Japanese About', s => /MainActivity/.test(s.foreground));
  assert.deepEqual(editing(state()), editing(before));
  assert.deepEqual(state().sets, before.sets);
});
