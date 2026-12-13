import { lookup, validatePayload } from '../../scripts/contracts/runtime.mjs';

// APIRequestContext traffic (seeding and persistence reads) does not raise page events.
export function verifyApi(verified) {
  return async (method, url, data, response) => {
    const contract = lookup(method, url);
    if (!contract) return;
    validatePayload(contract, 'request', data);
    const body = response.headers()['content-type']?.includes('json') ? await response.json() : undefined;
    validatePayload(contract, 'response', body, response.status());
    verified.add(contract.operationId);
  };
}
