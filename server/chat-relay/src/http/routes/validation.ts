import { LIMITS, cleanName } from "../../protocol.js";

/** Shared JSON-schema fragments (Fastify validates request bodies against them before a handler runs). */
export const emailSchema = { type: "string", minLength: 3, maxLength: 254 } as const;
export const passwordSchema = { type: "string", minLength: 8, maxLength: 128 } as const;
export const displayNameSchema = { type: "string", minLength: 1, maxLength: LIMITS.senderNameLength } as const;
export const deviceIdSchema = { type: "string", minLength: 1, maxLength: LIMITS.idLength, pattern: "^[A-Za-z0-9._-]+$" } as const;

/** Lowercased, trimmed; null if it doesn't look like an address. Deliverability is a matter for a verification email. */
export function normalizeEmail(raw: string): string | null {
  const email = raw.trim().toLowerCase();
  return /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email) ? email : null;
}

/** Cleaned like room names (invisible characters out, whitespace collapsed, trimmed); null if nothing is left. */
export function cleanDisplayName(raw: string): string | null {
  const name = cleanName(raw);
  return name.length > 0 && name.length <= LIMITS.senderNameLength ? name : null;
}
