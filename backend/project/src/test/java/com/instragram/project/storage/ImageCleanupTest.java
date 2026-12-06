package com.instragram.project.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import com.instragram.project.exception.StorageException;
import com.instragram.project.support.InMemoryImageStorage;
import java.util.Arrays;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Drives the registered synchronizations by hand, in Spring's order (afterCommit,
 * then afterCompletion), so each outcome can be tested without a database.
 */
class ImageCleanupTest {

	private final InMemoryImageStorage storage = new InMemoryImageStorage();
	private final ImageCleanup cleanup = new ImageCleanup(storage);

	@BeforeEach
	void startSynchronization() {
		TransactionSynchronizationManager.initSynchronization();
		storage.put("a", new byte[]{1}, "image/png");
		storage.put("b", new byte[]{1}, "image/png");
		storage.put("c", new byte[]{1}, "image/png");
	}

	@AfterEach
	void clearSynchronization() {
		TransactionSynchronizationManager.clearSynchronization();
	}

	private static void complete(int status) {
		for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
			if (status == TransactionSynchronization.STATUS_COMMITTED) {
				sync.afterCommit();
			}
			sync.afterCompletion(status);
		}
	}

	// The new object of a write that rolled back is an orphan: delete it.
	@Test
	void deleteOnRollback_deletesTheKey_whenRolledBack() {
		cleanup.deleteOnRollback("a");
		complete(TransactionSynchronization.STATUS_ROLLED_BACK);
		assertThat(storage.contains("a")).isFalse();
	}

	@Test
	void deleteOnRollback_keepsTheKey_whenCommitted() {
		cleanup.deleteOnRollback("a");
		complete(TransactionSynchronization.STATUS_COMMITTED);
		assertThat(storage.contains("a")).isTrue();
	}

	// An unknown outcome may have committed; deleting then could leave a row
	// pointing at a missing object, which is worse than an orphan.
	@Test
	void deleteOnRollback_keepsTheKey_whenOutcomeIsUnknown() {
		cleanup.deleteOnRollback("a");
		complete(TransactionSynchronization.STATUS_UNKNOWN);
		assertThat(storage.contains("a")).isTrue();
	}

	@Test
	void deleteAfterCommit_deletesTheKey_whenCommitted() {
		cleanup.deleteAfterCommit("a");
		complete(TransactionSynchronization.STATUS_COMMITTED);
		assertThat(storage.contains("a")).isFalse();
	}

	// Catches the replaced image going even though the row still points at it.
	@Test
	void deleteAfterCommit_keepsTheKey_whenRolledBack() {
		cleanup.deleteAfterCommit("a");
		complete(TransactionSynchronization.STATUS_ROLLED_BACK);
		assertThat(storage.contains("a")).isTrue();
	}

	@Test
	void deleteAfterCommit_registersNothing_forNull() {
		cleanup.deleteAfterCommit(null);
		assertThat(TransactionSynchronizationManager.getSynchronizations()).isEmpty();
	}

	@Test
	void deleteAllAfterCommit_deletesEveryKey_skippingNulls() {
		cleanup.deleteAllAfterCommit(Arrays.asList("a", null, "b"));
		complete(TransactionSynchronization.STATUS_COMMITTED);
		assertThat(storage.contains("a")).isFalse();
		assertThat(storage.contains("b")).isFalse();
		assertThat(storage.contains("c")).isTrue();
	}

	@Test
	void deleteAllAfterCommit_registersNothing_forOnlyNulls() {
		cleanup.deleteAllAfterCommit(Arrays.asList(null, null));
		assertThat(TransactionSynchronizationManager.getSynchronizations()).isEmpty();
	}

	// The user's delete already committed; a storage outage must not turn it into an error.
	@Test
	void afterCommitCleanup_swallowsStorageErrors() {
		ImageStorage failing = mock(ImageStorage.class);
		doThrow(new StorageException("down", null)).when(failing).deleteAll(any());
		new ImageCleanup(failing).deleteAllAfterCommit(Arrays.asList("a"));

		assertDoesNotThrow(() -> complete(TransactionSynchronization.STATUS_COMMITTED));
	}

	@Test
	void rollbackCleanup_swallowsStorageErrors() {
		ImageStorage failing = mock(ImageStorage.class);
		doThrow(new StorageException("down", null)).when(failing).delete("a");
		new ImageCleanup(failing).deleteOnRollback("a");

		assertDoesNotThrow(() -> complete(TransactionSynchronization.STATUS_ROLLED_BACK));
	}
}
