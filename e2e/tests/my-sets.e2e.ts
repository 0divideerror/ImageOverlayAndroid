import assert from 'node:assert/strict';
import { editing, named, seed, state, waitState } from '../support';
import { test } from '@e2e-dev/mobile';
import { expect } from 'e2e';

/** Verify the complete saved-set lifecycle using the debug app and a synthetic source. */
test('SET-01 SET-03 SET-06 SET-07 a saved set can be created renamed found by search and deleted', async ({ app, screen }) => {
  seed();
  await app.open();
  await expect(screen.getByText('Change image')).toBeVisible();
  await screen.getByRole('button', /^My sets$/i).tap();
  await expect(screen.getByText('No saved sets yet.')).toBeVisible();
  await screen.getByRole('button', /^Save current set$/i).tap();
  await screen.getByRole('textbox').fill('PoC receipt');
  await screen.getByRole('button', /^Save$/i).tap();
  await expect(screen.getByLabel(/^Preview PoC receipt\./)).toBeVisible();

  await screen.getByLabel('Rename PoC receipt').tap();
  await screen.getByRole('textbox').fill('Renamed receipt');
  await screen.getByRole('button', /^Save$/i).tap();
  await expect(screen.getByLabel(/^Preview Renamed receipt\./)).toBeVisible();

  await screen.getByRole('textbox').fill('no matching name');
  await expect(screen.getByText('No matching sets.')).toBeVisible();
  await screen.getByRole('textbox').fill('Renamed receipt');
  await expect(screen.getByLabel(/^Preview Renamed receipt\./)).toBeVisible();

  await screen.getByLabel('Delete Renamed receipt').tap();
  await screen.getByRole('button', /^Delete$/i).tap();
  await expect(screen.getByText('No saved sets yet.')).toBeVisible();
});

/** SET-04/05: An update must be confirmed and later load the edited state, not the stale record. */
test('SET-04 SET-05 cancel update then confirm update and restore the resulting set', async ({ app, screen }) => {
  seed('saved');
  await app.open();
  await expect(screen.getByText('Image selected')).toBeVisible();
  const old = named(state(), 'Reference receipt');
  await screen.getByText('My sets').tap();
  await screen.getByLabel('Update Reference receipt').tap();
  await screen.getByRole('button', /^Cancel$/i).tap();
  assert.deepEqual(named(state(), 'Reference receipt'), old);
  await screen.getByLabel('Update Reference receipt').tap();
  await screen.getByRole('button', /^Update$/i).tap();
  await waitState('confirmed update replaces the old edits', s => s.sets.some(v => v.name === old.name && v.cuts === '' && v.timestamp > old.timestamp));
  await screen.getByLabel(/^Preview Reference receipt\./).tap();
  await expect(screen.getByText('Restore the saved image, crop and page layout.')).toBeVisible();
  await screen.getByRole('button', /^Load$/i).tap();
  await expect(screen.getByText('Image selected')).toBeVisible();
  const current = state();
  assert.equal(current.cuts, '');
  assert.equal(current.overlap, 0);
  assert.deepEqual(current.crop, [0, 0, 0, 0]);
});

/** SET-05/08: A missing saved source cannot be loaded, and must not disrupt a valid current image. */
test('SET-05 SET-08 missing saved source disables loading and preserves current selection', async ({ app, screen }) => {
  seed('missing-set');
  await app.open();
  await expect(screen.getByText('Image selected')).toBeVisible();
  const before = state();
  await screen.getByText('My sets').tap();
  await screen.getByLabel(/^Preview Missing receipt\./).tap();
  await expect(screen.getByText('The original image was deleted or cannot be accessed. Check the image or update the set.')).toBeVisible();
  await expect(screen.getByRole('button', /^Load$/i)).toBeDisabled();
  await screen.getByRole('button', /^Cancel$/i).tap();
  await expect(screen.getByLabel(/^Preview Missing receipt\./)).toBeVisible();
  assert.deepEqual(editing(state()), editing(before));
  assert.deepEqual(state().sets, before.sets);
});

/** SET-02/03/06: Conflicting names and cancelled deletions must not mutate the saved records. */
test('SET-02 SET-03 SET-06 duplicate rename and cancelled deletion leave both records unchanged', async ({ app, screen }) => {
  seed('two-sets');
  await app.open();
  await expect(screen.getByText('Image selected')).toBeVisible();
  const before = state();
  await screen.getByText('My sets').tap();
  await screen.getByLabel('Rename Reference receipt').tap();
  await screen.getByRole('textbox').fill('Other receipt');
  await screen.getByRole('button', /^Save$/i).tap();
  await expect(screen.getByText('That name is already in use.')).toBeVisible();
  await expect(screen.getByRole('button', /^Cancel$/i)).toBeVisible();
  assert.deepEqual(state().sets, before.sets);
  await screen.getByRole('button', /^Cancel$/i).tap();
  // A dialog dismissal and keyboard animation are asynchronous on Android.
  await expect(screen.getByText('That name is already in use.')).toBeHidden();
  await screen.scrollUntilVisible(screen.getByLabel('Delete Reference receipt'), { direction: 'down' });
  await screen.getByLabel('Delete Reference receipt').tap();
  await screen.getByRole('button', /^Cancel$/i).tap();
  await expect(screen.getByLabel(/^Preview Reference receipt\./)).toBeVisible();
  assert.deepEqual(state().sets, before.sets);
  assert.equal(state().sourceExists, true);
});

/** SET-01/05: Restore the saved content after the current image is cleared; verify all stored edit fields. */
test('SET-01 SET-05 saved crop pages and overlap restore after clearing the editor', async ({ app, screen }) => {
  seed('saved');
  await app.open();
  await expect(screen.getByText('Image selected')).toBeVisible();
  const original = named(state(), 'Reference receipt');
  await screen.getByLabel('Clear selection').tap();
  await waitState('editor is empty', s => s.uri === null);
  await screen.getByText('My sets').tap();
  await expect(screen.getByRole('button', /^Save current set$/i)).toBeDisabled();
  await screen.getByLabel(/^Preview Reference receipt\./).tap();
  await expect(screen.getByText('Restore the saved image, crop and page layout.')).toBeVisible();
  await screen.getByRole('button', /^Load$/i).tap();
  await expect(screen.getByText('Image selected')).toBeVisible();
  const restored = await waitState('saved selection restored', s => s.uri === original.uri && s.cuts === original.cuts);
  assert.deepEqual(editing(restored), editing(original));
  assert.deepEqual(restored.sets, [original]);
  assert.equal(restored.running, false);
});
