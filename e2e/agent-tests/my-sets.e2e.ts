import assert from 'node:assert/strict';
import { test } from '@e2e-dev/mobile';
import { expect } from 'e2e';
import { editing, named, seed, state, waitState } from '../support';

/** SET-01/02: Let the agent save a named set, then independently validate its entire saved editing state. */
test('SET-01 SET-02 the agent saves a named set without altering the current editing state', async ({ app, agent, screen }) => {
  seed('edited');
  await app.open();
  await expect(screen.getByText('Image selected')).toBeVisible();
  const before = state();
  await agent.act('Open My sets and save the currently selected synthetic image as a set named Agent receipt. Do not change the image or settings. Stay on the saved-set list.');
  await expect(screen.getByLabel(/^Preview Agent receipt\./)).toBeVisible();
  const after = await waitState('saved set persisted', s => s.sets.some(v => v.name === 'Agent receipt'));
  const saved = named(after, 'Agent receipt');
  assert.deepEqual(editing(saved), editing(before));
  assert.ok(saved.timestamp > 0);
  assert.deepEqual(editing(after), editing(before));
});

/** SET-03/07: A renamed set remains searchable and its saved payload and timestamp do not change. */
test('SET-03 SET-07 the agent renames an existing set and finds it by search', async ({ app, agent, screen }) => {
  seed('two-sets');
  await app.open();
  await expect(screen.getByText('Image selected')).toBeVisible();
  const old = named(state(), 'Reference receipt');
  await agent.act('Open My sets, rename Reference receipt to Weekly receipt, then search for Weekly. Leave the filtered results open. Do not edit or delete Other receipt.');
  await expect(screen.getByLabel(/^Preview Weekly receipt\./)).toBeVisible();
  await expect(screen.getByLabel(/^Preview Other receipt\./)).toBeHidden();
  const after = await waitState('rename persisted', s => s.sets.some(v => v.name === 'Weekly receipt'));
  assert.deepEqual(named(after, 'Weekly receipt'), { ...old, name: 'Weekly receipt' });
  assert.equal(after.sets.length, 2);
});

/** SET-05: Restore a different saved crop and page layout through the actual detail screen. */
test('SET-05 the agent restores a saved set with its original crop page layout and overlap', async ({ app, agent, screen }) => {
  seed('saved');
  await app.open();
  await expect(screen.getByText('Image selected')).toBeVisible();
  const original = named(state(), 'Reference receipt');
  await agent.act('Open My sets, preview Reference receipt, and load it into the main editor. Do not display an overlay or change any settings after loading.');
  await expect(screen.getByText('Image selected')).toBeVisible();
  const after = await waitState('saved settings restored', s => s.cuts === original.cuts && s.overlap === original.overlap);
  assert.deepEqual(after.crop, original.crop);
  assert.equal(after.uri, original.uri);
  assert.equal(after.index, original.index);
  assert.equal(after.running, false);
});

/** SET-05/08: A user must see an unavailable source and cannot load it. */
test('SET-05 SET-08 the agent opens a missing saved image and loading remains disabled', async ({ app, agent, screen }) => {
  seed('missing-set');
  await app.open();
  await expect(screen.getByText('Image selected')).toBeVisible();
  const before = state();
  await agent.act('Open My sets and open the preview of Missing receipt. Leave the detail dialog open after it finishes loading. Do not delete or update anything.');
  await expect(screen.getByText('The original image was deleted or cannot be accessed. Check the image or update the set.')).toBeVisible();
  await expect(screen.getByRole('button', /^Load$/i)).toBeDisabled();
  assert.deepEqual(editing(state()), editing(before));
  assert.deepEqual(state().sets, before.sets);
});

/** SET-06: Confirming deletion affects only the chosen record, not the source or another set. */
test('SET-06 the agent deletes one saved set without deleting its source or another set', async ({ app, agent, screen }) => {
  seed('two-sets');
  await app.open();
  await expect(screen.getByText('Image selected')).toBeVisible();
  const other = named(state(), 'Other receipt');
  await agent.act('Open My sets and delete only Reference receipt. Confirm the deletion and leave the list open. Keep Other receipt and do not clear the selected image.');
  await expect(screen.getByLabel(/^Preview Other receipt\./)).toBeVisible();
  const after = await waitState('only the chosen set is removed', s => s.sets.length === 1 && s.sets[0].name === 'Other receipt' && s.sourceExists);
  assert.deepEqual(after.sets, [other]);
  assert.ok(after.uri);
});
