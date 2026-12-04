import FollowList from "@/components/follow/FollowList";

interface FollowerListProps {
  profileUsername: string;
}

function FollowerList({ profileUsername }: FollowerListProps) {
  return <FollowList profileUsername={profileUsername} listType="followers" />;
}

export default FollowerList;
