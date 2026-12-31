import { execFileSync } from 'node:child_process';
import { test } from '@e2e-dev/mobile';
import { expect } from 'e2e';

test('agent saves a named set', async ({ app, agent, screen }) => {
  execFileSync('python3', ['fixture.py'], { stdio: 'inherit' });
  await app.open();
  await agent.act('Open My sets and save the currently selected synthetic image as a set named Agent receipt. Do not change the image or settings.');
  // The result is independently checked without a model.
  await expect(screen.getByLabel(/^Preview Agent receipt\./)).toBeVisible();
});
