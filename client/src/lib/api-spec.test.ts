import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import openapiTS, { astToString } from "openapi-typescript";
import { describe, expect, it } from "vitest";

describe("API spec types", () => {
  it("are generated from the current spec (run `npm run gen:api` after changing it)", async () => {
    const here = (path: string) =>
      readFileSync(fileURLToPath(new URL(path, import.meta.url)), "utf8");
    const generated = astToString(await openapiTS(here("../../../backend/api/openapi.yaml")));
    const committed = here("./api-schema.gen.ts");
    expect(committed.slice(committed.indexOf("export"))).toBe(
      generated.slice(generated.indexOf("export")),
    );
  });
});
