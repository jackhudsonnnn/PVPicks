import { createContext, useContext, type ReactNode } from "react";
import type { User } from "./api";

const SignedIn = createContext<User | null>(null);

/** Makes `user` the signed-in account for everything inside (`useUser`). */
export function SignedInUser({ user, children }: { user: User; children: ReactNode }) {
  return <SignedIn.Provider value={user}>{children}</SignedIn.Provider>;
}

/** The signed-in account. Only signed-in views call this; anywhere else it's a programming error. */
export function useUser(): User {
  const user = useContext(SignedIn);
  if (!user) throw new Error("useUser() is only for views inside <SignedInUser>.");
  return user;
}
