package com.instragram.project.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/** Keys come from the detected type, never from the client's filename. */
class ImageKeysTest {

	@Test
	void newKey_isFolderUuidAndExtensionOfDetectedType() {
		assertThat(ImageKeys.newKey("posts", "image/png")).matches("posts/[0-9a-f-]{36}\\.png");
		assertThat(ImageKeys.newKey("avatars", "image/jpeg")).matches("avatars/[0-9a-f-]{36}\\.jpg");
		assertThat(ImageKeys.newKey("posts", "image/gif")).endsWith(".gif");
		assertThat(ImageKeys.newKey("posts", "image/webp")).endsWith(".webp");
	}

	// A replaced image always gets a new key, so a rollback never overwrites the
	// old object and a cached URL never shows the new bytes.
	@Test
	void newKey_isDifferentEveryCall() {
		assertThat(ImageKeys.newKey("posts", "image/png")).isNotEqualTo(ImageKeys.newKey("posts", "image/png"));
	}

	@Test
	void newKey_rejectsTypesOutsideTheAllowList() {
		assertThrows(IllegalArgumentException.class, () -> ImageKeys.newKey("posts", "image/svg+xml"));
	}
}
