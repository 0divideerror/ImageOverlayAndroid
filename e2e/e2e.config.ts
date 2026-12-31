import type { E2EConfig } from 'e2e';
import { mobile } from '@e2e-dev/mobile';

export default {
  tests: 'tests/**/*.e2e.ts',
  targets: [{
    name: 'android',
    engine: mobile({ platform: 'android', device: process.env.ANDROID_SERIAL || 'emulator-5554' }),
    app: { bundleId: 'io.github.zerodivideerror.imageoverlay.preview' },
  }],
  workers: 1,
  retries: 0,
  timeout: 180_000,
  assertionTimeout: 15_000,
  // CI locator tests do not need continuous recording; retain failure diagnostics.
  video: 'off',
  trace: 'retain-on-failure',
  reporters: ['list', 'junit'],
} satisfies E2EConfig;
