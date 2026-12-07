/**
 * Unwraps a JSON-quoted scalar string (e.g. `"\"minimax_cn\""` -> `"minimax_cn"`),
 * while accepting already-unquoted plain strings from unit-test mocks seamlessly.
 */
export function unwrapJsonScalar(value?: string | null): string {
  if (value == null) return '';
  const trimmed = value.trim();
  if (trimmed.length >= 2 && trimmed.startsWith('"') && trimmed.endsWith('"')) {
    try {
      const parsed: unknown = JSON.parse(trimmed);
      if (typeof parsed === 'string') {
        return parsed;
      }
    } catch {
      // Fall back to original string if not valid JSON.
    }
  }
  return value;
}
