import { useAuth } from "@/auth/useAuth";
import FollowerList from "@/components/follow/FollowerList";

function YourFollowerList() {
  const { username: loggedInUsername } = useAuth();
  return <FollowerList profileUsername={loggedInUsername || ""} />;
}

export default YourFollowerList;

export function YourFollowerListRouted() {
  return <YourFollowerList />;
}
