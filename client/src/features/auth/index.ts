/** Auth: the session API (`/me`, Google sign-in, sign-out), the sign-in page (players and admins alike), Google's `/welcome` sign-up and the demo's account picker. Other code imports this feature only from here. */
export { currentUser, signInAs, signOut } from "./api";
export { GoogleWelcome } from "./welcome";
export { SignIn } from "./sign-in";
