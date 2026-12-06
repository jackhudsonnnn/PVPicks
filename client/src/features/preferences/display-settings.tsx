import { SunMoon, Clock, Palette, Sparkles, Type } from "lucide-react";
import type { CSSProperties } from "react";
import { SegmentedTabs } from "@/components/segmented-tabs";
import { SettingRow, SettingsSection } from "@/components/settings";
import { Switch } from "@/components/ui/switch";
import { cn } from "@/lib/utils";
import type { ThemePref, MotionPref, TextSize } from "./display";
import { FELTS, feltFor } from "./felts";
import { useSettings } from "./settings-provider";

export function DisplaySettings() {
  const { display, updateDisplay } = useSettings();
  return (
    <div className="space-y-4">
      <SettingsSection title="Display" description="Saved on this device.">
        <SettingRow icon={SunMoon} label="Theme" description="Light or dark colors.">
          <SegmentedTabs<ThemePref>
            size="sm"
            ariaLabel="Theme"
            tabs={[
              { id: "dark", label: "Dark" },
              { id: "light", label: "Light" },
              { id: "device", label: "Match device" },
            ]}
            value={display.theme}
            onChange={(v) => updateDisplay({ theme: v })}
          />
        </SettingRow>
        <SettingRow icon={Type} label="Text size" description="Scales the whole app.">
          <SegmentedTabs<TextSize>
            size="sm"
            ariaLabel="Text size"
            tabs={[
              { id: "small", label: "Small" },
              { id: "default", label: "Default" },
              { id: "large", label: "Large" },
            ]}
            value={display.textSize}
            onChange={(v) => updateDisplay({ textSize: v })}
          />
        </SettingRow>
        <SettingRow
          icon={Palette}
          label="Felt color"
          description={`The tables and card games. ${feltFor(display.felt).name}.`}
        >
          <div role="group" aria-label="Felt color" className="flex flex-wrap gap-2">
            {FELTS.map((felt) => {
              const chosen = feltFor(display.felt).id === felt.id;
              return (
                <button
                  key={felt.id}
                  type="button"
                  aria-label={felt.name}
                  aria-pressed={chosen}
                  title={felt.name}
                  onClick={() => updateDisplay({ felt: felt.id })}
                  style={
                    {
                      "--swatch-h": felt.hue,
                      "--swatch-c": felt.chroma,
                      "--swatch-lift": felt.lift,
                    } as CSSProperties
                  }
                  className={cn(
                    "felt-swatch size-8 rounded-full border border-foreground/15 shadow-inner transition-transform hover:scale-110",
                    chosen && "ring-2 ring-primary ring-offset-2 ring-offset-surface",
                  )}
                />
              );
            })}
          </div>
        </SettingRow>
        <SettingRow
          icon={Sparkles}
          label="Animations"
          description="Card swaps and players joining or leaving seats."
        >
          <SegmentedTabs<MotionPref>
            size="sm"
            ariaLabel="Animations"
            tabs={[
              { id: "device", label: "Match device" },
              { id: "reduced", label: "Reduced" },
              { id: "full", label: "Full" },
            ]}
            value={display.motion}
            onChange={(v) => updateDisplay({ motion: v })}
          />
        </SettingRow>
        <SettingRow
          icon={Clock}
          htmlFor="d-clock"
          label="24-hour clock"
          description="For new messages and tickets."
          control={
            <Switch
              id="d-clock"
              checked={display.clock24h}
              onCheckedChange={(v) => updateDisplay({ clock24h: v })}
            />
          }
        />
      </SettingsSection>
    </div>
  );
}
