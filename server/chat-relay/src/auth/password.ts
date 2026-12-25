import { randomBytes, scrypt as scryptCb, timingSafeEqual, type ScryptOptions } from "node:crypto";

const scrypt = (password: string, salt: Buffer, keylen: number, options: ScryptOptions) =>
  new Promise<Buffer>((resolve, reject) =>
    scryptCb(password, salt, keylen, options, (err, key) => (err ? reject(err) : resolve(key)))
  );

const KEY_LENGTH = 32;
const BLOCK_SIZE = 8;
const PARALLELISM = 1;

/**
 * Password hashing with scrypt from node:crypto: memory-hard, built in, so this part is always "real" and needs no
 * optional package. Stored as `scrypt$N$r$p$salt$hash` (base64), so the cost can be raised later and old hashes still
 * verify.
 */
export class PasswordHasher {
  /** A hash of a random password, compared against when the email is unknown so both paths take the same time. */
  private dummy?: Promise<string>;

  constructor(private readonly cost: number = 1 << 15) {}

  async hash(password: string): Promise<string> {
    const salt = randomBytes(16);
    const key = await scrypt(password, salt, KEY_LENGTH, this.options(this.cost));
    return ["scrypt", this.cost, BLOCK_SIZE, PARALLELISM, salt.toString("base64"), key.toString("base64")].join("$");
  }

  async verify(password: string, stored: string): Promise<boolean> {
    const [scheme, n, r, p, salt, hash] = stored.split("$");
    if (scheme !== "scrypt" || !salt || !hash) return false;
    const expected = Buffer.from(hash, "base64");
    const key = await scrypt(password, Buffer.from(salt, "base64"), expected.length, {
      ...this.options(Number(n)),
      r: Number(r),
      p: Number(p),
    });
    return key.length === expected.length && timingSafeEqual(key, expected);
  }

  /** Burns the same time as a real verify, for logins with an unknown email (no user-enumeration by timing). */
  async verifyDummy(password: string): Promise<false> {
    this.dummy ??= this.hash(randomBytes(16).toString("hex"));
    await this.verify(password, await this.dummy);
    return false;
  }

  private options(n: number): ScryptOptions {
    // scrypt needs 128 * N * r bytes; Node's default 32 MiB cap is just below what N = 2^15 needs.
    return { N: n, r: BLOCK_SIZE, p: PARALLELISM, maxmem: 256 * n * BLOCK_SIZE };
  }
}
