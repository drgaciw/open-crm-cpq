/** The acceptance denominator is independent of which workflows were discovered or ran. */
export const required = Object.freeze(
  Array.from({ length: 14 }, (_, index) => 'UAT-' + String(index + 1).padStart(2, '0')),
);

export function mandatoryCompletion(entries, expected = required) {
  const incomplete = expected.filter((id) => {
    const results = entries.filter((entry) => entry.id === id);
    return results.length !== 1 || results[0].status !== 'PASS';
  });
  return { required: expected.length, passed: expected.length - incomplete.length, incomplete };
}

/** The resource family is sufficient to diagnose routing without retaining tokens or customer IDs. */
export function requestEvidence(method, url, status) {
  const match = new URL(url).pathname.match(/^\/api\/v1\/(?:cpq\/)?([a-z-]+)(?:\/|$)/);
  if (match) return { method, resource: match[1], status };
}
