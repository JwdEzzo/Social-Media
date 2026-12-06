package com.instragram.project.storage;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Object storage has no transactions, so services register these hooks on the
 * current one: the object a failed write stored goes on rollback, and the object a
 * successful write replaced or removed goes after commit. Failures here are logged
 * and swallowed: they leave an orphaned object, never a broken row or a failed
 * request. Call only inside {@code @Transactional} methods; outside one, Spring
 * throws IllegalStateException.
 */
@Slf4j
@Component
public class ImageCleanup {

	private final ImageStorage storage;

	public ImageCleanup(ImageStorage storage) {
		this.storage = storage;
	}

	/**
	 * Deletes {@code key} if the transaction rolls back. Not on an unknown outcome:
	 * that may have committed, and then the row would point at a missing object.
	 */
	public void deleteOnRollback(String key) {
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCompletion(int status) {
				if (status != STATUS_ROLLED_BACK) {
					return;
				}
				try {
					storage.delete(key);
				} catch (RuntimeException e) {
					log.warn("Could not delete {} after a rollback; it is now orphaned", key, e);
				}
			}
		});
	}

	/** Deletes {@code key} once the transaction commits. Does nothing for null. */
	public void deleteAfterCommit(String key) {
		if (key == null) {
			return;
		}
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				try {
					storage.delete(key);
				} catch (RuntimeException e) {
					log.warn("Could not delete {} after commit; it is now orphaned", key, e);
				}
			}
		});
	}

	/** Deletes every non-null key once the transaction commits, in as few requests as storage allows. */
	public void deleteAllAfterCommit(Collection<String> keys) {
		List<String> present = keys.stream().filter(Objects::nonNull).toList();
		if (present.isEmpty()) {
			return;
		}
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				try {
					storage.deleteAll(present);
				} catch (RuntimeException e) {
					log.warn("Could not delete {} after commit; they are now orphaned", present, e);
				}
			}
		});
	}
}
