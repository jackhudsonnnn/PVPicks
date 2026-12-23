import type { ReportReason } from "./api";

export const REPORT_REASONS: { id: ReportReason; label: string; description: string }[] = [
  { id: "harassment", label: "Harassment", description: "Bullying, threats or targeting someone." },
  {
    id: "settlement",
    label: "Won't settle",
    description: "Refusing to settle a standing, or pressuring someone to.",
  },
  { id: "spam", label: "Spam", description: "Ads, scams, links or flooding the chat." },
  { id: "offensive", label: "Offensive", description: "Hateful, sexual or violent content." },
  { id: "other", label: "Other", description: "Something else. Tell us what happened." },
];
