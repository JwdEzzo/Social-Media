import ProfileView from "@/components/profile/ProfileView";

function YourProfilePage() {
  return <ProfileView isOwnProfile={true} />;
}

export default YourProfilePage;

//
//
//

export function YourProfilePageRouted() {
  return <YourProfilePage />;
}
