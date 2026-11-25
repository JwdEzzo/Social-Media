import { describe, expect, it } from "vitest";
import { Bell, Heart, MessageCircle, UserPlus } from "lucide-react";
import { NotificationType } from "@/types/enums";
import { getNotificationDetails } from "@/utils/notification-details";

describe("getNotificationDetails", () => {
  // One row per NotificationType, listed by hand. A type added to the enum
  // without a row here fails the completeness test below, and a copy-pasted
  // message (two types saying "liked your post") fails its own row.
  const rows: [NotificationType, string, typeof Heart, string][] = [
    [NotificationType.POST_LIKE, "liked your post", Heart, "text-red-500"],
    [
      NotificationType.COMMENT_LIKE,
      "liked your comment",
      Heart,
      "text-red-500",
    ],
    [NotificationType.REPLY_LIKE, "liked your reply", Heart, "text-red-500"],
    [
      NotificationType.COMMENT,
      "commented on your post",
      MessageCircle,
      "text-blue-500",
    ],
    [
      NotificationType.REPLY,
      "replied to your comment",
      MessageCircle,
      "text-purple-500",
    ],
    [
      NotificationType.FOLLOW,
      "started following you",
      UserPlus,
      "text-green-600",
    ],
    [
      NotificationType.FOLLOW_REQUEST_SENT,
      "sent you a follow request",
      UserPlus,
      "text-yellow-600",
    ],
    [
      NotificationType.FOLLOW_REQUEST_ACCEPTED,
      "accepted your follow request",
      UserPlus,
      "text-indigo-600",
    ],
  ];

  it.each(rows)('%s reads "%s"', (type, message, icon, colour) => {
    const details = getNotificationDetails(type);

    expect(details.message).toBe(message);
    expect(details.icon).toBe(icon);
    expect(details.iconClassName).toContain(colour);
  });

  // Guards the table above: without it, a new enum member would just have no
  // row and nothing would notice.
  it("has a row for every NotificationType", () => {
    expect(rows.map(([type]) => type).sort()).toEqual(
      Object.values(NotificationType).sort(),
    );
  });

  // The backend can add a type before the frontend knows it. The lookup must
  // still give something renderable, or the notification list would crash
  // reading `.icon` of undefined.
  it("falls back to a generic message and the bell for an unknown type", () => {
    const details = getNotificationDetails("STORY_MENTION" as NotificationType);

    expect(details).toEqual({
      message: "interacted with you",
      icon: Bell,
      iconClassName: "text-muted-foreground",
      bgColor: "bg-muted",
    });
  });
});
