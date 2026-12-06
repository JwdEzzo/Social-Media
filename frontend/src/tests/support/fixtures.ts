import type { PagedModel } from "@/types/api-response";
import { AccountStatus, NotificationType } from "@/types/enums";
import type {
  GetCommentResponse,
  GetCurrentUserResponse,
  GetPostResponse,
  GetReplyResponse,
  GetUserResponse,
  LoginResponse,
  FollowRequestResponse,
  NotificationResponse,
} from "@/types/response-types";

// Response bodies as the backend sends them, typed with the frontend's types. Each
// builder names the backend test that pins its JSON keys; all three must agree.
// Pass overrides for the fields a test cares about.

// POST /users/login. Backend: AppUserControllerTest (token, username, and
// that password is absent); fields match
// dto/security/response/LoginResponse.java.
export function aLoginResponse(overrides: Partial<LoginResponse> = {}) {
  return {
    token: "jwt-alice",
    username: "alice001",
    ...overrides,
  } satisfies LoginResponse;
}

// Backend: AppUserControllerTest (username, accountStatus, and that password
// is absent); fields match dto/user/response/GetUserResponse.java.
export function aUser(overrides: Partial<GetUserResponse> = {}) {
  return {
    id: 1,
    username: "alice001",
    bioText: "",
    profilePictureUrl: null,
    createdAt: "2026-11-01T10:00:00",
    updatedAt: "2026-11-01T10:00:00",
    accountStatus: AccountStatus.PUBLIC,
    ...overrides,
  } satisfies GetUserResponse;
}

// GET /users/me. Backend: AppUserControllerTest (email, username, and that
// password and tokenVersion are absent); fields match
// dto/user/response/GetCurrentUserResponse.java.
export function aCurrentUser(overrides: Partial<GetCurrentUserResponse> = {}) {
  return {
    ...aUser(),
    email: "alice001@example.com",
    ...overrides,
  } satisfies GetCurrentUserResponse;
}

// Backend: PostControllerTest (id, username, imageUrl, description, and that
// imageData is absent); fields match
// dto/post/response/GetPostResponse.java. imageUrl is shaped like the backend's
// presigned storage URL (bucket host, object key, signature query).
export function aPost(overrides: Partial<GetPostResponse> = {}) {
  return {
    id: 1,
    username: "alice001",
    profilePictureUrl: null,
    imageUrl:
      "http://localhost:9000/instagram/posts/3f1c2a4e-0000-4000-8000-000000000001.png?X-Amz-Signature=test",
    description: "A post",
    createdAt: "2026-11-01T10:00:00",
    updatedAt: "2026-11-01T10:00:00",
    comments: [],
    ...overrides,
  } satisfies GetPostResponse;
}

// Backend: CommentControllerTest (content[0].id, content, createdAt,
// appUser.username, and that appUser.email/password and post are absent);
// fields match dto/comment/response/GetCommentResponse.java.
export function aComment(overrides: Partial<GetCommentResponse> = {}) {
  return {
    id: 10,
    content: "Nice post",
    createdAt: "2026-11-01T10:00:00",
    appUser: aUser({ id: 2, username: "bob002" }),
    ...overrides,
  } satisfies GetCommentResponse;
}

// Backend: CommentReplyControllerTest (same keys as a comment); fields match
// dto/reply/response/GetReplyResponse.java.
export function aReply(overrides: Partial<GetReplyResponse> = {}) {
  return {
    id: 7,
    content: "Thanks",
    createdAt: "2026-11-01T10:00:00",
    appUser: aUser(),
    ...overrides,
  } satisfies GetReplyResponse;
}

// Backend: NotificationControllerTest (id, sender.username, notificationType,
// entityId, createdAt, and isRead: notifications_serialiseReadFlagAsIsRead).
export function aNotification(overrides: Partial<NotificationResponse> = {}) {
  return {
    id: 1,
    sender: aUser({ id: 2, username: "bob002" }),
    notificationType: NotificationType.POST_LIKE,
    entityId: 1,
    isRead: false,
    createdAt: "2026-11-01T10:00:00",
    ...overrides,
  } satisfies NotificationResponse;
}

// Backend: FollowRequestControllerTest (content[0].requestId, requesterUsername,
// targetUsername, status, createdAt); fields match
// dto/follow/response/FollowRequestResponse.java. bob002 asks alice001.
export function aFollowRequest(overrides: Partial<FollowRequestResponse> = {}) {
  return {
    requestId: 42,
    requesterUsername: "bob002",
    requesterProfilePictureUrl: null,
    targetUsername: "alice001",
    targetProfilePictureUrl: null,
    status: "PENDING",
    createdAt: "2026-11-01T10:00:00",
    ...overrides,
  } satisfies FollowRequestResponse;
}

// Spring's PagedModel<T>. Backend: PostControllerTest / NotificationControllerTest
// (content[...], page.totalElements, page.size). Defaults to a single, last
// page holding `items`; pass `page` to describe a page of a longer list.
export function aPage<T>(
  items: T[],
  page: Partial<PagedModel<T>["page"]> = {},
): PagedModel<T> {
  return {
    content: items,
    page: {
      size: 10,
      number: 0,
      totalElements: items.length,
      totalPages: items.length === 0 ? 0 : 1,
      ...page,
    },
  };
}
