import assert from 'node:assert/strict';
import { test } from '@e2e-dev/mobile';
import { expect } from 'e2e';
import { seed, state, waitState } from '../support';

/** EDIT-01/03/04: Natural-language page editing has a deterministic persisted outcome. */
test('EDIT-01 EDIT-03 EDIT-04 the agent resets crop and makes three overlapping pages', async ({ app, agent, screen }) => {
  seed('edited');
  await app.open();
  await expect(screen.getByText('Image selected')).toBeVisible();
  const before = state();
  await agent.act('Reset the image crop to the full original, then increase the page count from two to three. Keep the existing 20 percent page overlap unchanged. Do not turn on the overlay.');
  await expect(screen.getByText('3 pages')).toBeVisible();
  const after = await waitState('three pages and reset crop persisted', s =>
    s.cuts.split(',').length === 2 && s.crop.every(v => v === 0) && s.overlap === 20 && s.index === 0);
  assert.equal(after.uri, before.uri);
  assert.equal(after.running, false);
});

/** IMG-04: Clearing the current source must preserve its saved reference and original data. */
test('IMG-04 the agent clears the current image without deleting its original or saved set', async ({ app, agent, screen }) => {
  seed('saved');
  await app.open();
  await expect(screen.getByText('Image selected')).toBeVisible();
  const before = state();
  await agent.act('Clear the currently selected image using the main editor controls. Do not delete any saved sets or open the system image picker. Leave the empty preview displayed.');
  await expect(screen.getByLabel('Tap to select an image')).toBeVisible();
  const after = await waitState('source cleared', s => s.uri === null && s.sourceExists && !s.running);
  assert.deepEqual(after.sets, before.sets);
});

/** OVL-01/02: The agent must actually launch the overlay service, not merely claim success. */
test('OVL-01 OVL-02 the agent starts the overlay from the selected image', async ({ app, agent, screen }) => {
  seed();
  await app.open();
  await expect(screen.getByText('Image selected')).toBeVisible();
  await agent.act('Display the selected image as an overlay using the Show overlay control. Leave the overlay running and stay in this app.');
  await waitState('actual overlay service started', s => s.running && s.uri !== null && !s.touchThrough);
  await expect(screen.getByText('Overlay is visible')).toBeVisible();
});
