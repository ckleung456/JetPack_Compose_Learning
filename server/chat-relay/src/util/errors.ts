/** An error with an HTTP status and a stable machine-readable code; the REST layer renders it as {error: {code, message}}. */
export class AppError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    message?: string,
    readonly headers: Record<string, string> = {}
  ) {
    super(message ?? code);
  }
}

export const unauthorized = (code = "unauthorized", message?: string) => new AppError(401, code, message);
