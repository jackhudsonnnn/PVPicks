import { useQuery } from "@tanstack/react-query";
import { getConfig, type AppMode, type FormRules } from "./config-api";

export type { AppMode, FormRules };

/**
 * `GET /config`; undefined until it answers. An unreachable backend (restarting, say) is retried every few seconds
 * rather than guessed at. It never changes while the page is open.
 */
function useConfig() {
  return useQuery({
    queryKey: ["config"],
    queryFn: ({ signal }) => getConfig(signal),
    staleTime: Infinity,
    refetchInterval: (state) => (state.state.status === "error" ? 3000 : false),
  }).data;
}

/** The backend's mode; undefined until it answers. */
export function useAppMode(): AppMode | undefined {
  return useConfig()?.mode;
}

/**
 * The server's form rules, for live hints; undefined until `/config` answers (sign-in waits for it, so every signed-in
 * form has them). Without them a hint stays quiet and the server's answer on submit says what's wrong.
 */
export function useFormRules(): FormRules | undefined {
  return useConfig()?.forms;
}

/** Whether players and admins sign in with Google here (`GET /config`); undefined until it answers. */
export function useGoogleSignIn(): boolean | undefined {
  return useConfig()?.googleSignIn;
}
