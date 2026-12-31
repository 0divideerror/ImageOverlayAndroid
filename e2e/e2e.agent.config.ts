import type { E2EConfig } from 'e2e';
import { chatgpt } from 'e2e/oauth/chatgpt';
import base from './e2e.config.ts';

// Deliberately separate from CI, with explicit local subscription opt-in.
export default {
  ...base,
  tests: 'agent-tests/**/*.e2e.ts',
  output: '.e2e-agent',
  agents: {
    default: {
      model: chatgpt(process.env.E2E_CHATGPT_MODEL || 'gpt-6-luna'),
      system: 'Test only the ImageOverlay preview app and its synthetic fixture.',
    },
  },
} satisfies E2EConfig;
