import type { E2EConfig } from 'e2e';
import { openai } from '@ai-sdk/openai';
import base from './e2e.config.ts';

// Live API-backed PoC; OAuth stays available independently for local experiments.
// AI SDK reads OPENAI_API_KEY from the environment. Never store the key here.
export default {
  ...base,
  tests: 'agent-tests/**/*.e2e.ts',
  output: '.e2e-agent',
  timeout: 240_000,
  retries: 0,
  // Disable replay so even a repeat run measures live agent execution.
  cache: 'off',
  trace: 'on',
  video: 'on',
  reporters: ['list', 'junit', 'markdown'],
  agents: {
    default: {
      model: openai(process.env.E2E_OPENAI_MODEL || 'gpt-4.1-mini'),
      maxSteps: 20,
      maxModelCalls: 20,
      system: 'Test only the ImageOverlay preview app and its synthetic fixture. Do not leave the app or access other apps, accounts, files, or websites. Stop if the requested task cannot be completed on the test app.',
    },
  },
} satisfies E2EConfig;
