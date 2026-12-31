import { execFileSync } from 'node:child_process';
import { test } from '@e2e-dev/mobile';
import { expect } from 'e2e';

/** Verify the complete saved-set lifecycle using the debug app and a synthetic source. */
test('a saved set can be created renamed found by search and deleted', async ({ app, screen }) => {
  execFileSync('python3', ['fixture.py'], { stdio: 'inherit' });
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
