import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { Heart, Palette, UserCheck, UserPlus, UserRound } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { SegmentedTabs } from "@/components/segmented-tabs";
import { SettingRow, SettingsSection } from "@/components/settings";
import { DeleteAccountSection } from "./delete-account";
import { SignOutOthersSection } from "./sign-out-others";
import { HUE_BG, useUser } from "@/features/people";
import { DisplaySettings } from "./display-settings";
import { INVITE_MODES } from "@/features/social";
import { HUES, normalizeUsername, type Hue } from "./profile-rules";
import { useFormRules } from "@/lib/app-mode";
import { textProblem } from "@/lib/form-rules";
import { cn } from "@/lib/utils";
import { backendErrorMessage } from "@/lib/api-client";
import { ActionStatus } from "@/components/action-status";
import { usePreferencesActions, withSentInvites } from "./actions";
import { getInvitePreferences, type InviteMode, type InvitePreferences } from "./api";
import { userKey } from "@/lib/query-keys";
import { LoadingList } from "@/components/loading";

const INVITE_ROWS = [
  {
    key: "friends",
    icon: Heart,
    label: "Friends",
    description: "Hosts you follow who follow you back.",
  },
  {
    key: "following",
    icon: UserCheck,
    label: "Hosts you follow",
    description: "Hosts you follow who don't follow you back.",
  },
  {
    key: "followers",
    icon: UserPlus,
    label: "Hosts who follow you",
    description: "Hosts who follow you, if you don't follow them back.",
    // No Open: they can only send a request (owner decision, 2026-12-23; the server refuses Open).
    modes: ["request", "closed"],
  },
] as const satisfies readonly {
  key: keyof InvitePreferences;
  icon: unknown;
  label: string;
  description: string;
  modes?: readonly InviteMode[];
}[];

/** Preferences: who can add you to tables, and your account (username, color). */
export function PreferencesPage({
  onAccountDeleted,
}: {
  /** Signs out with a "deleted" notice once the account is gone. */
  onAccountDeleted: () => void;
}) {
  const user = useUser();
  const [tab, setTab] = useState<"tables" | "account" | "display">("tables");
  const actions = usePreferencesActions();
  return (
    <div className="space-y-6">
      <h1 className="font-display text-3xl font-bold uppercase">Preferences</h1>
      <SegmentedTabs
        ariaLabel="Preference sections"
        tabs={[
          { id: "tables", label: "Tables" },
          { id: "account", label: "Account" },
          { id: "display", label: "Display" },
        ]}
        value={tab}
        onChange={setTab}
      />
      <ActionStatus
        actions={actions}
        pendingText="A preference change may not have been saved."
        checkText="Check your preferences first."
      />
      {tab === "tables" ? (
        <InviteSettings actions={actions} />
      ) : tab === "display" ? (
        <DisplaySettings />
      ) : (
        // Keyed by username so the form resets to the saved name after a rename.
        <div className="space-y-6">
          <AccountSettings key={user.username} actions={actions} />
          <SignOutOthersSection />
          <DeleteAccountSection username={user.username} onDeleted={onAccountDeleted} />
        </div>
      )}
    </div>
  );
}

function InviteSettings({ actions }: { actions: ReturnType<typeof usePreferencesActions> }) {
  const user = useUser();
  const query = useQuery({
    queryKey: userKey(user.id, "invite-preferences"),
    queryFn: ({ signal }) => getInvitePreferences(signal),
  });
  if (query.isPending)
    return <LoadingList label="Loading invite settings" rows={2} rowClassName="h-12" />;
  if (query.isError) return <p role="alert">{backendErrorMessage(query.error)}</p>;
  const preferences = withSentInvites(query.data, actions.sending);
  return (
    <SettingsSection
      title="Adding you to tables"
      info={
        <p>
          How hosts can add you, by how you're connected. Requests appear as invitations on Home.
          Hosts who follow you starts Closed.
        </p>
      }
    >
      {INVITE_ROWS.map((row) => {
        const mode = preferences[row.key];
        return (
          <SettingRow key={row.key} icon={row.icon} label={row.label} description={row.description}>
            <SegmentedTabs<InviteMode>
              size="sm"
              ariaLabel={`${row.label}: who can add you`}
              tabs={INVITE_MODES.filter(
                (m) => !("modes" in row) || (row.modes as readonly InviteMode[]).includes(m.id),
              ).map((m) => ({ id: m.id, label: m.label, disabled: actions.blocked }))}
              value={mode}
              onChange={(value) =>
                actions.start({ kind: "invites", ...preferences, [row.key]: value })
              }
            />
            <p className="mt-2 text-xs text-muted-foreground">
              {INVITE_MODES.find((m) => m.id === mode)?.description}
            </p>
          </SettingRow>
        );
      })}
    </SettingsSection>
  );
}

function AccountSettings({ actions }: { actions: ReturnType<typeof usePreferencesActions> }) {
  const user = useUser();
  // The color you just tapped, until your profile has it.
  const shownHue = actions.sending.reduce(
    (hue, intent) => (intent.kind === "profile" && intent.hue) || hue,
    user.hue,
  );
  const rules = useFormRules();
  const [username, setUsername] = useState(user.username);
  const [problem, setProblem] = useState<string | null>(null);
  const changed = normalizeUsername(username) !== user.username;

  function saveUsername(event: React.FormEvent) {
    event.preventDefault();
    const invalid = textProblem(rules?.username, normalizeUsername(username));
    setProblem(invalid);
    if (invalid || !changed) return;
    actions.start({ kind: "profile", username: normalizeUsername(username) });
  }

  return (
    <div className="space-y-6">
      <SettingsSection title="Profile">
        <SettingRow icon={UserRound} label="Username" description={rules?.username.hint ?? ""}>
          <form className="flex flex-wrap gap-2" onSubmit={saveUsername}>
            <Input
              aria-label="Username"
              value={username}
              disabled={actions.blocked}
              onChange={(event) => setUsername(event.target.value)}
              className="max-w-56"
            />
            <Button type="submit" size="sm" disabled={actions.blocked || actions.busy || !changed}>
              Save username
            </Button>
          </form>
          {problem && <p role="alert">{problem}</p>}
        </SettingRow>
        <SettingRow icon={Palette} label="Color" description="Your avatar color.">
          <div role="radiogroup" aria-label="Avatar color" className="flex gap-2">
            {HUES.map((hue: Hue) => (
              <button
                key={hue}
                type="button"
                role="radio"
                aria-checked={shownHue === hue}
                aria-label={`Color ${hue}`}
                disabled={actions.blocked}
                onClick={() => shownHue !== hue && actions.start({ kind: "profile", hue })}
                className={cn(
                  "size-8 rounded-full border-2",
                  HUE_BG[hue],
                  shownHue === hue ? "border-foreground" : "border-transparent",
                )}
              />
            ))}
          </div>
        </SettingRow>
      </SettingsSection>
    </div>
  );
}
