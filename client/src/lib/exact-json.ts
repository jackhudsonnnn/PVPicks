import { parse, parseNumberAndBigInt } from "lossless-json";
import { z } from "zod";
import { BackendError, parsed } from "@/lib/api-client";

/** A 64-bit integer from an exact read: a number when it's safe, else a bigint; always a bigint once parsed. */
export const exactInteger = z
  .union([z.number().int().safe(), z.bigint()])
  .transform((value) => BigInt(value))
  .refine((value) => value >= -9223372036854775808n && value <= 9223372036854775807n);

/** Parses a JSON response without losing precision in 64-bit integers, then validates it. */
export async function readExact<T>(response: Response, schema: z.ZodType<T, unknown>): Promise<T> {
  const text = await response.text();
  let value: unknown;
  try {
    value = parse(text, null, {
      parseNumber: (text) => {
        const number = parseNumberAndBigInt(text);
        return typeof number === "bigint" &&
          number >= BigInt(Number.MIN_SAFE_INTEGER) &&
          number <= BigInt(Number.MAX_SAFE_INTEGER)
          ? Number(number)
          : number;
      },
    });
  } catch (error) {
    if (error instanceof SyntaxError) throw new BackendError("The backend returned invalid JSON.");
    throw error;
  }
  return parsed(value, schema);
}
