package com.instragram.project.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.instragram.project.dto.notification.NotificationResponse;
import com.instragram.project.enums.NotificationType;
import com.instragram.project.exception.ForbiddenException;
import com.instragram.project.exception.NotFoundException;
import com.instragram.project.mapper.MappingMethods;
import com.instragram.project.model.AppUser;
import com.instragram.project.model.Notification;
import com.instragram.project.repository.NotificationRepository;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

/**
 * MappingMethods is mocked here; its notification converters are tested in
 * {@code MappingMethodsTest}.
 * <p>
 * User ids are above 127 and every call passes them as separate literals
 * ({@code 200L, 200L}), never one shared variable. Autoboxing caches only
 * -128..127, so two {@code 200L}s are different {@code Long} objects: a check
 * written with {@code ==} instead of {@code equals} would treat a user's own
 * request as someone else's and these tests would fail.
 * <p>
 * The cast: ali (id 200) receives, bob (id 300) sends.
 */
@ExtendWith(MockitoExtension.class)
class NotificationServiceTest {

	@Mock
	NotificationRepository notificationRepository;
	@Mock
	MappingMethods mappingMethods;

	@InjectMocks
	NotificationService notificationService;

	private static AppUser user(Long id) {
		AppUser user = new AppUser();
		user.setId(id);
		return user;
	}

	private static Notification notification(Long id) {
		Notification notification = new Notification();
		notification.setId(id);
		return notification;
	}

	// ---------------------------------------------------------------- create

	// All four fields land on the saved row, and it starts unread so the bell
	// counts it. A swapped recipient/sender would notify bob of his own like.
	@Test
	void createNotification_savesUnreadNotification_whenSenderIsSomeoneElse() {
		// Arrange
		AppUser ali = user(200L);
		AppUser bob = user(300L);
		ArgumentCaptor<Notification> saved = ArgumentCaptor.forClass(Notification.class);

		// Act
		notificationService.createNotification(ali, bob, NotificationType.COMMENT, 40L);

		// Assert
		verify(notificationRepository).save(saved.capture());
		assertSame(ali, saved.getValue().getRecipient());
		assertSame(bob, saved.getValue().getSender());
		assertEquals(NotificationType.COMMENT, saved.getValue().getNotificationType());
		assertEquals(40L, saved.getValue().getEntityId());
		assertFalse(saved.getValue().isRead());
	}

	/**
	 * Liking your own post must not notify you. Two separate AppUser objects
	 * stand for the same person, as when the caller and the post owner are
	 * loaded by different queries, so the skip has to compare ids, not
	 * instances (and, per the class note, not boxed ids with {@code ==}).
	 */
	@Test
	void createNotification_savesNothing_whenUserActsOnOwnContent() {
		// Arrange
		AppUser aliAsOwner = user(200L);
		AppUser aliAsActor = user(200L);

		// Act
		notificationService.createNotification(aliAsOwner, aliAsActor, NotificationType.POST_LIKE, 10L);

		// Assert
		verifyNoInteractions(notificationRepository);
	}

	// ---------------------------------------------------------------- list

	// Each row goes through the mapper, and the total survives the map. Page
	// size 1 with total 5 is a full page, so PageImpl keeps the 5; a service
	// that rebuilt the page from the content would report 1. assertSame, not
	// equals: NotificationResponse is @Data, so any two empty ones are equal.
	@Test
	void getNotificationsForUser_returnsMappedPage_whenRequesterIsRecipient() {
		// Arrange
		PageRequest pageable = PageRequest.of(0, 1);
		Notification row = notification(5L);
		NotificationResponse response = new NotificationResponse();
		Page<Notification> page = new PageImpl<>(List.of(row), pageable, 5);
		when(notificationRepository.findByRecipientId(200L, pageable)).thenReturn(page);
		when(mappingMethods.convertNotificationToNotificationResponse(row)).thenReturn(response);

		// Act
		Page<NotificationResponse> result = notificationService.getNotificationsForUser(200L, 200L, pageable);

		// Assert
		assertEquals(1, result.getContent().size());
		assertSame(response, result.getContent().get(0));
		assertEquals(5, result.getTotalElements());
	}

	// Reading someone else's inbox is refused before any query runs.
	@Test
	void getNotificationsForUser_throwsForbidden_whenRequesterIsNotRecipient() {
		// Act
		assertThrows(ForbiddenException.class,
		      () -> notificationService.getNotificationsForUser(200L, 300L, PageRequest.of(0, 10)));

		// Assert
		verifyNoInteractions(notificationRepository, mappingMethods);
	}

	// ---------------------------------------------------------------- unread count

	// The exact-argument stub proves it counts UNREAD rows (false), not read ones.
	@Test
	void getUnreadCount_returnsUnreadCount_whenRequesterIsRecipient() {
		// Arrange
		when(notificationRepository.countByRecipientIdAndIsRead(200L, false)).thenReturn(3L);

		// Act
		long count = notificationService.getUnreadCount(200L, 200L);

		// Assert
		assertEquals(3L, count);
	}

	@Test
	void getUnreadCount_throwsForbidden_whenRequesterIsNotRecipient() {
		// Act
		assertThrows(ForbiddenException.class, () -> notificationService.getUnreadCount(200L, 300L));

		// Assert
		verifyNoInteractions(notificationRepository);
	}

	// ---------------------------------------------------------------- latest 3

	// Pass-through: the repository's list goes to the list mapper as-is.
	@Test
	void getLatest3Notifications_returnsMappedList_whenRequesterIsRecipient() {
		// Arrange
		List<Notification> rows = List.of(notification(5L), notification(6L));
		List<NotificationResponse> responses = List.of(new NotificationResponse(), new NotificationResponse());
		when(notificationRepository.findFirst3ByRecipientIdOrderByCreatedAtDesc(200L)).thenReturn(rows);
		when(mappingMethods.convertListNotificationToListNotificationResponse(rows)).thenReturn(responses);

		// Act
		List<NotificationResponse> result = notificationService.getLatest3Notifications(200L, 200L);

		// Assert
		assertSame(responses, result);
	}

	@Test
	void getLatest3Notifications_throwsForbidden_whenRequesterIsNotRecipient() {
		// Act
		assertThrows(ForbiddenException.class, () -> notificationService.getLatest3Notifications(200L, 300L));

		// Assert
		verifyNoInteractions(notificationRepository, mappingMethods);
	}

	// ---------------------------------------------------------------- mark one

	@Test
	void markAsRead_savesNotificationAsRead_whenRequesterIsRecipient() {
		// Arrange
		Notification row = notification(5L);
		when(notificationRepository.existsByIdAndRecipientId(5L, 200L)).thenReturn(true);
		when(notificationRepository.findById(5L)).thenReturn(Optional.of(row));

		// Act
		notificationService.markAsRead(5L, 200L);

		// Assert
		assertTrue(row.isRead());
		verify(notificationRepository).save(row);
	}

	// One answer for "not yours" and "doesn't exist", so nobody can probe which
	// notification ids exist by trying them.
	@Test
	void markAsRead_throwsForbidden_whenNotRecipientOrMissing() {
		// Arrange
		when(notificationRepository.existsByIdAndRecipientId(5L, 300L)).thenReturn(false);

		// Act
		assertThrows(ForbiddenException.class, () -> notificationService.markAsRead(5L, 300L));

		// Assert
		verify(notificationRepository, never()).findById(any());
		verify(notificationRepository, never()).save(any());
	}

	/**
	 * Replays a delete landing between the two queries: the ownership check
	 * still saw the row, then its post was deleted (taking the notification
	 * with it) before the load. The caller gets a 404 rather than a
	 * NoSuchElementException from an unchecked {@code get()} (a 500), and
	 * nothing is saved.
	 */
	@Test
	void markAsRead_throwsNotFound_whenDeletedAfterOwnershipCheck() {
		// Arrange
		when(notificationRepository.existsByIdAndRecipientId(5L, 200L)).thenReturn(true);
		when(notificationRepository.findById(5L)).thenReturn(Optional.empty());

		// Act
		NotFoundException e = assertThrows(NotFoundException.class, () -> notificationService.markAsRead(5L, 200L));

		// Assert
		assertEquals("Notification with id 5 was not found.", e.getMessage());
		verify(notificationRepository, never()).save(any());
	}

	// ---------------------------------------------------------------- mark all

	// Every unread row is flipped and they go back in one saveAll, not one
	// save per row.
	@Test
	void markAllAsRead_savesEveryUnreadAsRead_whenRequesterIsRecipient() {
		// Arrange
		Notification first = notification(5L);
		Notification second = notification(6L);
		List<Notification> unread = List.of(first, second);
		when(notificationRepository.findByRecipientIdAndIsRead(200L, false)).thenReturn(unread);

		// Act
		notificationService.markAllAsRead(200L, 200L);

		// Assert
		assertTrue(first.isRead());
		assertTrue(second.isRead());
		verify(notificationRepository).saveAll(unread);
	}

	// Nothing unread, nothing to write.
	@Test
	void markAllAsRead_savesNothing_whenNoUnread() {
		// Arrange
		when(notificationRepository.findByRecipientIdAndIsRead(200L, false)).thenReturn(List.of());

		// Act
		notificationService.markAllAsRead(200L, 200L);

		// Assert
		verify(notificationRepository, never()).saveAll(anyList());
	}

	@Test
	void markAllAsRead_throwsForbidden_whenRequesterIsNotRecipient() {
		// Act
		assertThrows(ForbiddenException.class, () -> notificationService.markAllAsRead(200L, 300L));

		// Assert
		verifyNoInteractions(notificationRepository);
	}

	// ---------------------------------------------------------------- deletes

	// The four values address one notification; mixing up recipient and sender
	// would delete nothing and leave a "liked your post" for a removed like.
	@Test
	void deleteEntityNotification_deletesByAllFourKeys() {
		// Act
		notificationService.deleteEntityNotification(200L, 300L, NotificationType.POST_LIKE, 10L);

		// Assert
		verify(notificationRepository).deleteByRecipientIdAndSenderIdAndNotificationTypeAndEntityId(200L, 300L,
		      NotificationType.POST_LIKE, 10L);
	}

	@Test
	void deleteFollowNotification_deletesByRecipientSenderAndType() {
		// Act
		notificationService.deleteFollowNotification(200L, 300L, NotificationType.FOLLOW);

		// Assert
		verify(notificationRepository).deleteByRecipientIdAndSenderIdAndNotificationType(200L, 300L,
		      NotificationType.FOLLOW);
	}

	// The lists tell the query what entityId means for each type. A type in the
	// wrong list is matched against the wrong table's ids and would delete
	// some other content's notifications or leave this content's behind.
	@Test
	void deleteAllForPost_groupsTypesByWhatEntityIdHolds() {
		// Act
		notificationService.deleteAllForPost(10L);

		// Assert
		verify(notificationRepository).deleteAllForPost(10L, List.of(NotificationType.POST_LIKE),
		      List.of(NotificationType.COMMENT, NotificationType.COMMENT_LIKE),
		      List.of(NotificationType.REPLY, NotificationType.REPLY_LIKE));
	}

	// Same type grouping as deleteAllForPost, for the account-wide cleanup.
	@Test
	void deleteAllForAccount_groupsTypesByWhatEntityIdHolds() {
		// Act
		notificationService.deleteAllForAccount(7L);

		// Assert
		verify(notificationRepository).deleteAllForAccount(7L, List.of(NotificationType.POST_LIKE),
		      List.of(NotificationType.COMMENT, NotificationType.COMMENT_LIKE),
		      List.of(NotificationType.REPLY, NotificationType.REPLY_LIKE));
	}

	/**
	 * Guards the enum rather than the method: a new content notification type
	 * (say, POST_MENTION) has to be sorted into one of the three lists, or
	 * deleting a post would leave its notifications pointing at nothing. The
	 * follow types are the only ones whose entityId is not content.
	 */
	@SuppressWarnings("unchecked")
	@Test
	void deleteAllForPost_coversEveryContentType() {
		// Arrange
		ArgumentCaptor<List<NotificationType>> postTypes = ArgumentCaptor.forClass(List.class);
		ArgumentCaptor<List<NotificationType>> commentTypes = ArgumentCaptor.forClass(List.class);
		ArgumentCaptor<List<NotificationType>> replyTypes = ArgumentCaptor.forClass(List.class);
		Set<NotificationType> contentTypes = EnumSet.complementOf(EnumSet.of(NotificationType.FOLLOW,
		      NotificationType.FOLLOW_REQUEST_SENT, NotificationType.FOLLOW_REQUEST_ACCEPTED));

		// Act
		notificationService.deleteAllForPost(10L);

		// Assert
		verify(notificationRepository).deleteAllForPost(any(), postTypes.capture(), commentTypes.capture(),
		      replyTypes.capture());
		Set<NotificationType> covered = EnumSet.noneOf(NotificationType.class);
		covered.addAll(postTypes.getValue());
		covered.addAll(commentTypes.getValue());
		covered.addAll(replyTypes.getValue());
		assertEquals(contentTypes, covered);
	}

	// A comment's delete reaches its own, its replies' and their likes'
	// notifications, but never the post's likes.
	@Test
	void deleteAllForComment_passesCommentAndReplyTypes() {
		// Act
		notificationService.deleteAllForComment(40L);

		// Assert
		verify(notificationRepository).deleteAllForComment(40L,
		      List.of(NotificationType.COMMENT, NotificationType.COMMENT_LIKE),
		      List.of(NotificationType.REPLY, NotificationType.REPLY_LIKE));
	}

	@Test
	void deleteAllForReply_passesReplyTypes() {
		// Act
		notificationService.deleteAllForReply(70L);

		// Assert
		verify(notificationRepository).deleteAllForReply(70L,
		      List.of(NotificationType.REPLY, NotificationType.REPLY_LIKE));
	}
}
