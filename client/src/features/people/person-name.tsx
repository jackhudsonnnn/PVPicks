import { backendErrorMessage } from "@/lib/api-client";
import { LoadingText } from "@/components/loading";
import { useUser } from "./session";
import { useProfile } from "./use-person";

export function PersonName({ id }: { id: string }) {
  const user = useUser();
  if (id === user.id) return <>You</>;
  return <ProfileName id={id} />;
}

function ProfileName({ id }: { id: string }) {
  const query = useProfile(id);
  if (query.isPending) return <LoadingText />;
  if (query.isError) {
    return (
      <span>
        <span role="alert">
          Profile {id}: {backendErrorMessage(query.error)}{" "}
        </span>
        <button
          type="button"
          className="text-primary underline"
          onClick={() => void query.refetch()}
        >
          Retry profile
        </button>
      </span>
    );
  }
  return <>{"username" in query.data ? query.data.username : query.data.displayName}</>;
}
