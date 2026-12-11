import type { ReactNode } from "react";
import { render } from "@testing-library/react";
import { QueryClientProvider } from "@tanstack/react-query";
import { createQueryClient } from "@/lib/query-client";
import { SettingsProvider } from "@/features/preferences/settings-provider";

/** The app's query client (a 401 anywhere ends the session) without retries, so a failed request shows at once. */
export function testQueryClient() {
  const client = createQueryClient();
  client.setDefaultOptions({ queries: { retry: false } });
  return client;
}

/**
 * Renders `ui` with a fresh query client that doesn't retry (so a failed request shows at once), and optionally the
 * app's settings. Returns the client too, for tests that invalidate or seed queries.
 */
export function renderWithQuery(ui: ReactNode, { settings = false }: { settings?: boolean } = {}) {
  const client = testQueryClient();
  const result = render(
    <QueryClientProvider client={client}>
      {settings ? <SettingsProvider>{ui}</SettingsProvider> : ui}
    </QueryClientProvider>,
  );
  return { client, ...result };
}
