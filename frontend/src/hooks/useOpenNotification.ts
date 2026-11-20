import { useMarkOneAsReadMutation } from "@/api/notifications/notificationApi";
import { useNavigateToProfile } from "@/hooks/useNavigateToProfile";
import type { NotificationResponse } from "@/types/response-types";
import { toastOnError } from "@/utils/toast-on-error";

/**
 * Returns the click handler for a notification, shared by the Notifications page and
 * the bell dropdown: marks it read (if it isn't already), then opens the sender's profile.
 */
export function useOpenNotification() {
  const navigateToProfile = useNavigateToProfile();
  const [markOneAsRead] = useMarkOneAsReadMutation();

  return async function openNotification(
    notification: NotificationResponse,
  ): Promise<void> {
    // A failure still opens the profile; the toast (mounted at the app root)
    // survives the navigation and says the notification is still unread
    if (!notification.isRead) {
      await toastOnError(
        markOneAsRead(notification.id).unwrap(),
        "Couldn't mark the notification as read.",
      );
    }
    navigateToProfile(notification.sender.username);
  };
}
