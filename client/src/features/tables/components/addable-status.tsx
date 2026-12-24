import { Heart } from "lucide-react";
import type { Relationships } from "@/features/social";
import { addableStatus } from "@/features/tables/rules";

/** The line under a name on an add card: Friend, Follows you, or You follow them (they let hosts who follow them add them). */
export function AddableStatus({ relationships, id }: { relationships: Relationships; id: string }) {
  switch (addableStatus(relationships, id)) {
    case "friend":
      return (
        <>
          <Heart className="size-3 text-primary" /> Friend
        </>
      );
    case "follower":
      return <>Follows you</>;
    case "following":
      return <>You follow them</>;
  }
}
