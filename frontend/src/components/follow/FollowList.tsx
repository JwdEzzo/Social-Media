import {
  useGetFollowersByUserIdInfiniteQuery,
  useGetFollowingsByUserIdInfiniteQuery,
  useGetUserByUsernameQuery,
} from "@/api/users/userApi";
import {
  useGetFollowerCountQuery,
  useGetFollowingCountQuery,
  useIsFollowedQuery,
} from "@/api/followers/followApi";
import { usePagedList } from "@/hooks/usePagedList";
import { useCurrentUser } from "@/hooks/useCurrentUser";
import LoadMoreTrigger from "@/components/common/load-more-trigger";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import IncomingRequestsCard from "@/components/follow/incoming-request-card";
import CancellingRequestsCard from "@/components/follow/cancelling-requests-card";
import NavigateBack from "@/components/common/navigate-back";
import FollowButton from "@/components/follow/follow-button";
import UserRow from "@/components/common/user-row";
import {
  FullPageLoading,
  FullPageStatus,
} from "@/components/common/status-card";

interface FollowListProps {
  profileUsername: string;
  // followers: who follows profileUsername; following: who profileUsername follows
  listType: "followers" | "following";
}

// The followers or following page for a profile. Both lists look the same; they differ
// in which query fills them, the texts, and the request card shown above
// (incoming requests on followers, outgoing ones on following).
function FollowList({ profileUsername, listType }: FollowListProps) {
  const isFollowers = listType === "followers";

  const {
    loggedInUser,
    isMe,
    isLoading: isLoggedInUserLoading,
    isError: isLoggedInUserError,
  } = useCurrentUser();

  const {
    data: profileUser,
    isLoading: isProfileUserLoading,
    isError: isProfileUserError,
  } = useGetUserByUsernameQuery(profileUsername, {
    skip: !profileUsername,
  });

  const isOwnList = isMe(profileUsername);

  // A private account's lists are only for the owner and followers (the API
  // answers 403 otherwise), so check before asking for the list
  const isPrivateProfile = profileUser?.accountStatus === "PRIVATE";
  const {
    currentData: isFollowed,
    isLoading: isFollowStatusLoading,
    isError: isFollowStatusError,
  } = useIsFollowedQuery(profileUsername, {
    skip: !profileUsername || isOwnList || !isPrivateProfile,
  });
  const canSeeList = isOwnList || !isPrivateProfile || isFollowed === true;

  // Both queries are declared (hooks can't be conditional); only the one for this list runs
  const followersQuery = useGetFollowersByUserIdInfiniteQuery(
    profileUser?.id ?? 0,
    { skip: !profileUser?.id || !isFollowers || !canSeeList },
  );
  const followingsQuery = useGetFollowingsByUserIdInfiniteQuery(
    profileUser?.id ?? 0,
    { skip: !profileUser?.id || isFollowers || !canSeeList },
  );
  const usersQuery = isFollowers ? followersQuery : followingsQuery;
  const { isLoading: isUsersLoading } = usersQuery;

  const followers = usePagedList(followersQuery);
  const followings = usePagedList(followingsQuery);
  const {
    items: users,
    loadMore: loadMoreUsers,
    hasNextPage: hasMoreUsers,
    isFetchingNextPage: isFetchingMoreUsers,
    isListError: isUsersError,
    isLoadMoreError: isLoadMoreUsersError,
  } = isFollowers ? followers : followings;

  const { data: followerCount } = useGetFollowerCountQuery(profileUsername, {
    skip: !profileUsername || !isFollowers,
  });
  const { data: followingCount } = useGetFollowingCountQuery(profileUsername, {
    skip: !profileUsername || isFollowers,
  });
  const userCount = isFollowers ? followerCount : followingCount;

  const title = isFollowers
    ? isOwnList
      ? "Your Followers"
      : `${profileUsername}'s Followers`
    : isOwnList
      ? "Your Following"
      : `${profileUsername}'s Followings`;

  const emptyMessage = isFollowers
    ? isOwnList
      ? "You have no followers yet."
      : `No one is following ${profileUsername}`
    : isOwnList
      ? "You are not following anyone."
      : `${profileUsername} is not following anyone.`;

  if (
    isUsersLoading ||
    isLoggedInUserLoading ||
    isProfileUserLoading ||
    isFollowStatusLoading
  ) {
    return <FullPageLoading label="Loading profile..." />;
  }

  // Errors first: a failed current-user request also leaves loggedInUser
  // undefined, which the check below would report as "User Not Found"
  if (
    isUsersError ||
    isLoggedInUserError ||
    isProfileUserError ||
    isFollowStatusError
  ) {
    return (
      <FullPageStatus
        isError
        title="Error"
        message="Could not load profile"
        onRetry={() => window.location.reload()}
      />
    );
  }

  if (!loggedInUser) {
    return (
      <FullPageStatus
        title="User Not Found"
        message="The requested user does not exist"
      />
    );
  }

  if (!canSeeList) {
    return (
      <FullPageStatus
        title="This account is private"
        message={`Follow ${profileUsername} to see their ${isFollowers ? "followers" : "following"}.`}
      />
    );
  }

  return (
    <div className="min-h-svh w-full bg-background px-4 pt-16 pb-10">
      <NavigateBack />
      {/* The request cards list *my* requests, so they only belong on my own lists */}
      {isOwnList &&
        (isFollowers ? <IncomingRequestsCard /> : <CancellingRequestsCard />)}
      <Card className="mx-auto w-full max-w-lg gap-4 rounded-xl border-border shadow-none">
        <CardHeader>
          <div className="flex items-center justify-center">
            <CardTitle className="text-center text-base font-semibold">
              {title}
            </CardTitle>
          </div>
        </CardHeader>
        <CardContent>
          {userCount === 0 ? (
            <div className="py-10 text-center text-sm text-muted-foreground">
              {emptyMessage}
            </div>
          ) : (
            <div>
              {users.map((user) => (
                <UserRow
                  key={user.id}
                  username={user.username}
                  profilePictureUrl={user.profilePictureUrl}
                  action={
                    !isMe(user.username) && (
                      <FollowButton username={user.username} />
                    )
                  }
                />
              ))}
              <LoadMoreTrigger
                hasNextPage={hasMoreUsers}
                isFetchingNextPage={isFetchingMoreUsers}
                isError={isLoadMoreUsersError}
                onLoadMore={loadMoreUsers}
              />
            </div>
          )}
        </CardContent>
      </Card>
    </div>
  );
}

export default FollowList;
