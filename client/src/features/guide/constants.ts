import {
  Scale,
  Users,
  Handshake,
  Ban,
  Flag,
  Trash2,
  MessagesSquare,
  CheckCheck,
  Coins,
  Hourglass,
  Plus,
} from "lucide-react";

export const SECTIONS = [
  { id: "lifecycle", label: "Bet lifecycle" },
  { id: "modes", label: "Game modes" },
  { id: "strategy", label: "Strategy" },
  { id: "home-game", label: "Like a home game" },
  { id: "settling-up", label: "Starting points" },
  { id: "safety", label: "Safety and reports" },
  { id: "feedback", label: "Feedback" },
];

export const SOCIAL_POINTS = [
  {
    icon: Users,
    title: "Friends only",
    text: "Tables are invite-only groups of people who already know each other: friends, coworkers, roommates. It's game night with friends, not a public contest.",
  },
  {
    icon: Scale,
    title: "Nobody has an edge",
    text: "Every player gets the same rules. The host runs the table but never gets better odds or a bigger share, and neither do we.",
  },
  {
    icon: Handshake,
    title: "Good sports",
    text: "Points are only a score. Settling a table starts everyone over, and nothing carries over outside the game.",
  },
];

export const SETTLE_POINTS = [
  {
    icon: Coins,
    title: "Starting points",
    text: "Every table has starting points that its host picks. Everyone starts there, and you can't put more at risk than the points you have.",
  },
  {
    icon: Plus,
    title: "Top up",
    text: "Running low? The host can top you up to the starting points. It's posted in chat, and it shows beside your result when the table is settled.",
  },
  {
    icon: CheckCheck,
    title: "Settle table",
    text: "Once points have moved, the host can tap Settle table: everyone's result since the last time is posted in chat as up, down or even, and everyone starts again from the starting points. Past settles and their tickets stay in the Host tab and About.",
  },
  {
    icon: Handshake,
    title: "Settled",
    text: "The host ticks Settled once they've gone over your result with you. Only you and the host see it, and it never holds anything up.",
  },
  {
    icon: MessagesSquare,
    title: "Ask the host",
    text: "Disagreements about a result are sorted out by the people involved and the host, who sees every ticket and the standings in chat.",
  },
  {
    icon: Hourglass,
    title: "Take a break",
    text: "If you're playing more than you meant to, step away for a while and talk to someone you trust.",
  },
];

export const SAFETY_POINTS = [
  {
    icon: Flag,
    title: "Report",
    text: "Tap someone's profile or the ⋯ on a message to report harassment, spam or offensive content. Reports are private: the person isn't told who sent it.",
  },
  {
    icon: Ban,
    title: "Block",
    text: "Blocking is instant and private. Their chats are hidden for you, you stop following each other, and neither of you can add the other to a table.",
  },
  {
    icon: Trash2,
    title: "Delete anytime",
    text: "You can delete your account in Preferences, Account. So can your friends. Past tickets stay as “Deleted user” so totals add up.",
  },
];
