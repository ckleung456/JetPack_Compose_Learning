/**
 * Imports an optional npm package, or returns null when it isn't installed (`npm install --omit=optional`, or a
 * platform where it failed to build). The specifier is a variable, so TypeScript doesn't need the package's types to
 * compile: callers describe the small part of each API they use (see postgres.ts / redis.ts / jwt.ts).
 */
export async function tryImport<T>(specifier: string): Promise<T | null> {
  try {
    return (await import(specifier)) as T;
  } catch (e) {
    const code = (e as NodeJS.ErrnoException).code;
    if (code === "ERR_MODULE_NOT_FOUND" || code === "MODULE_NOT_FOUND") return null;
    throw e;
  }
}
