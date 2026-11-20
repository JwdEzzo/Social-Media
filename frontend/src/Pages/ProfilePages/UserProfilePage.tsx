import ProfilePage from "@/Pages/ProfilePages/ProfilePage";
import { useCurrentUser } from "@/hooks/useCurrentUser";
import { Navigate, useParams } from "react-router-dom";

function UserProfilePage() {
  return <ProfilePage isOwnProfile={false} />;
}

export default UserProfilePage;

//
//
//

// A typed URL, bookmark or shared link can point /users/<username> at the logged-in
// user. Send them to /me, which has the own-profile view, instead of showing them
// the other-user view with a Follow button on themselves.
export function UserProfilePageRouted() {
  const { username } = useParams<{ username: string }>();
  const { isMe } = useCurrentUser();

  if (isMe(username)) {
    return <Navigate to="/me" replace />;
  }

  return <UserProfilePage />;
}
