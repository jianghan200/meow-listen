import { createWorkerHandler } from './app';

/**
 * Cloudflare Worker entry point. All configuration is read per request and
 * validated fail-closed by loadConfig.
 */
export default {
  fetch: createWorkerHandler(),
};
