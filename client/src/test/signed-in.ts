import type { User } from "@/features/people";
import { user as fixtureUser } from "./api-fixtures";

let current: User = fixtureUser;

/**
 * The account `useUser()` gives a view rendered on its own in a test (outside the app's `<SignedInUser>`): the
 * fixture player unless a test signs in as someone else. Reset after every test (`test/setup.ts`).
 */
export function signInForTests(user: User) {
  current = user;
}

export function testUser(): User {
  return current;
}

export function resetTestUser() {
  current = fixtureUser;
}
