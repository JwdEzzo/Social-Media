import { beforeEach, describe, expect, it } from "vitest";
import { followApi } from "@/api/followers/followApi";
import { notificationApi } from "@/api/notifications/notificationApi";
import {
  answerEveryRequest,
  refetchesAfter,
  requestSentBy,
} from "@/tests/support/cache";
import { makeTestStore } from "@/tests/support/render";

const e = notificationApi.endpoints;

beforeEach(() => {
  answerEveryRequest();
});

describe("notificationApi request shape", () => {
  // NotificationController's mappings. None takes a user: the server reads
  // whose notifications from the token. The marks are body-less PUTs.
  it.each([
    [
      "getAllNotifications",
      e.getAllNotifications.initiate(),
      "GET",
      "/notifications",
      { page: "0", size: "10", sort: "createdAt,desc" },
    ],
    [
      "getUnreadNotificationCount",
      e.getUnreadNotificationCount.initiate(),
      "GET",
      "/notifications/unread-count",
      {},
    ],
    [
      "getLatest3Notifications",
      e.getLatest3Notifications.initiate(),
      "GET",
      "/notifications/latest-3",
      {},
    ],
    [
      "markOneAsRead",
      e.markOneAsRead.initiate(4),
      "PUT",
      "/notifications/mark-as-read/4",
      {},
    ],
    [
      "markAllAsRead",
      e.markAllAsRead.initiate(),
      "PUT",
      "/notifications/mark-all-as-read",
      {},
    ],
  ] as const)("%s", async (_name, action, method, path, query) => {
    const request = await requestSentBy(makeTestStore(), action);

    expect(request).toMatchObject({ method, path, query, body: undefined });
  });
});

describe("notificationApi cache invalidation", () => {
  // The three places a notification's read state shows: the notifications
  // page, the bell's unread badge and the bell's dropdown. A mark that missed
  // one would leave, say, the badge at 1 after the page shows everything
  // read. The incoming-requests count is on the same screen and has nothing
  // to do with read state, so it must stay.
  const onScreen = () => [
    e.getAllNotifications.initiate(),
    e.getUnreadNotificationCount.initiate(),
    e.getLatest3Notifications.initiate(),
    followApi.endpoints.getIncomingFollowRequestsCount.initiate(),
  ];

  it.each([
    [
      "markOneAsRead",
      e.markOneAsRead.initiate(4),
      "PUT /notifications/mark-as-read/4",
    ],
    [
      "markAllAsRead",
      e.markAllAsRead.initiate(),
      "PUT /notifications/mark-all-as-read",
    ],
  ] as const)(
    "%s refetches the page, the unread badge and the dropdown",
    async (_name, mutation, expectedSent) => {
      const { sent, refetched } = await refetchesAfter(
        makeTestStore(),
        onScreen(),
        mutation,
      );

      expect(sent).toBe(expectedSent);
      expect(refetched).toEqual([
        "GET /notifications",
        "GET /notifications/latest-3",
        "GET /notifications/unread-count",
      ]);
    },
  );
});
