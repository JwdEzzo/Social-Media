package com.instragram.project.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.instragram.project.model.AppUser;
import com.jayway.jsonpath.JsonPath;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Images from upload to the bytes their signed URLs serve. Files are sent as
 * {@code application/octet-stream}, so a stored {@code image/png} can only come from the bytes.
 * The 413 lives in {@code GlobalExceptionHandlerTest}: MockMvc skips the container's size check.
 */
class UploadFlowTest extends IntegrationTestBase {

	private static final String API = "/api/instagram";
	private static final String NOT_AN_IMAGE = "The uploaded file must be a JPEG, PNG, GIF or WebP image.";

	private AppUser alice;

	@BeforeEach
	void cast() {
		alice = givenUser("alice001");
	}

	/**
	 * alice uploads a PNG as a new post: the signed {@code imageUrl} in the post JSON serves the
	 * identical bytes with {@code Content-Type: image/png}. Catches bytes altered on the way in or
	 * out, a content type taken from the client (it sent {@code application/octet-stream}), and a
	 * URL the browser can't load.
	 */
	@Test
	void uploadedPng_isServedBackByteForByte_fromStorage_withTheDetectedType() throws Exception {
		byte[] png = image("png");

		createPost(alice, "a lake at dawn", file("image", "lake.png", png)).andExpect(status().isNoContent());
		long postId = onlyPostId(alice);

		HttpResponse<byte[]> served = fetch(imageUrlOf(alice, postId));
		assertThat(served.statusCode()).isEqualTo(200);
		assertThat(served.headers().firstValue("Content-Type")).hasValue("image/png");
		assertThat(served.body()).isEqualTo(png);
	}

	/**
	 * A text file named {@code lake.png} is refused with 400 and leaves no post. Catches
	 * validation by file name, and a post saved before its image is checked (an image-less post
	 * would break every grid). The row count is what the 400 can't show.
	 */
	@Test
	void textFileNamedPng_is400_andLeavesNoPost() throws Exception {
		byte[] text = "just some text, not a picture".getBytes(StandardCharsets.UTF_8);

		createPost(alice, "not really", file("image", "lake.png", text))
		      .andExpect(status().isBadRequest())
		      .andExpect(jsonPath("$.message").value(NOT_AN_IMAGE));

		assertThat(count("SELECT count(*) FROM posts")).isZero();
	}

	/**
	 * An edit with a GIF stores it under a new key, deletes the old object once the edit commits,
	 * and hands out a new URL that serves the GIF. Catches an overwrite in place (a cached URL
	 * would show the wrong bytes), an orphaned old object, or a stale URL from the cache.
	 */
	@Test
	void editWithNewImage_swapsTheKey_andDeletesTheOldObject() throws Exception {
		createPost(alice, "a lake at dawn", file("image", "lake.png", image("png"))).andExpect(status().isNoContent());
		long postId = onlyPostId(alice);
		String oldKey = imageKeyOf(postId);
		String oldUrl = imageUrlOf(alice, postId);
		byte[] gif = image("gif");

		editPost(alice, postId, "a lake at dusk", file("image", "dusk.gif", gif)).andExpect(status().isNoContent());

		String newKey = imageKeyOf(postId);
		assertThat(newKey).isNotEqualTo(oldKey).endsWith(".gif");
		assertThat(storedObjectExists(oldKey)).isFalse();
		String newUrl = imageUrlOf(alice, postId);
		assertThat(newUrl).isNotEqualTo(oldUrl);
		HttpResponse<byte[]> served = fetch(newUrl);
		assertThat(served.headers().firstValue("Content-Type")).hasValue("image/gif");
		assertThat(served.body()).isEqualTo(gif);
	}

	/**
	 * An edit with a new caption and a rejected file is a 400 and the caption does not change: the
	 * description is set before the file is checked, so only the transaction rollback undoes it.
	 * The key and its object stay as they were.
	 */
	@Test
	void editWithRejectedImage_rollsBackTheCaptionToo() throws Exception {
		createPost(alice, "a lake at dawn", file("image", "lake.png", image("png"))).andExpect(status().isNoContent());
		long postId = onlyPostId(alice);
		String key = imageKeyOf(postId);

		editPost(alice, postId, "a lake at dusk",
		      file("image", "dusk.png", "<html>not an image</html>".getBytes(StandardCharsets.UTF_8)))
		      .andExpect(status().isBadRequest())
		      .andExpect(jsonPath("$.message").value(NOT_AN_IMAGE));

		mvc.perform(getAs(alice, API + "/posts/get-by-id/" + postId))
		      .andExpect(jsonPath("$.description").value("a lake at dawn"));
		assertThat(imageKeyOf(postId)).isEqualTo(key);
		assertThat(storedObjectExists(key)).isTrue();
	}

	/**
	 * Uploading then replacing a profile picture swaps the account's key, deletes the old object
	 * once the swap commits, and the signed {@code profilePictureUrl} serves the new bytes. Catches
	 * an overwrite in place, an orphaned old object, and a URL that doesn't load.
	 */
	@Test
	void profilePicture_uploadThenReplace_deletesTheOldObject_andServesTheNewOne() throws Exception {
		// step: first picture
		updateProfilePicture(alice, file("profileImage", "me.png", image("png"))).andExpect(status().isNoContent());
		String oldKey = avatarKeyOf(alice);
		assertThat(oldKey).startsWith("avatars/").endsWith(".png");
		assertThat(fetch(avatarUrlOf(alice)).headers().firstValue("Content-Type")).hasValue("image/png");

		// step: replace it
		byte[] gif = image("gif");
		updateProfilePicture(alice, file("profileImage", "me.gif", gif)).andExpect(status().isNoContent());

		String newKey = avatarKeyOf(alice);
		assertThat(newKey).isNotEqualTo(oldKey).endsWith(".gif");
		assertThat(storedObjectExists(oldKey)).isFalse();
		HttpResponse<byte[]> served = fetch(avatarUrlOf(alice));
		assertThat(served.statusCode()).isEqualTo(200);
		assertThat(served.headers().firstValue("Content-Type")).hasValue("image/gif");
		assertThat(served.body()).isEqualTo(gif);
	}

	private ResultActions createPost(AppUser owner, String description, MockMultipartFile image) throws Exception {
		return mvc.perform(multipart(API + "/posts/upload").file(image)
		      .param("description", description)
		      .header(HttpHeaders.AUTHORIZATION, bearer(owner)));
	}

	private ResultActions editPost(AppUser owner, long postId, String description, MockMultipartFile image)
	      throws Exception {
		return mvc.perform(multipart(HttpMethod.PUT, API + "/posts/edit-with-upload/" + postId).file(image)
		      .param("description", description)
		      .header(HttpHeaders.AUTHORIZATION, bearer(owner)));
	}

	private ResultActions updateProfilePicture(AppUser user, MockMultipartFile image) throws Exception {
		return mvc
		      .perform(multipart(HttpMethod.PUT, API + "/users/username/" + user.getUsername() + "/update-profile-upload")
		            .file(image)
		            .header(HttpHeaders.AUTHORIZATION, bearer(user)));
	}

	/** The id of {@code owner}'s only post, read from their grid (the upload returns no body). */
	private long onlyPostId(AppUser owner) throws Exception {
		String body = mvc.perform(getAs(owner, API + "/posts/user/" + owner.getUsername()))
		      .andExpect(jsonPath("$.content.length()").value(1))
		      .andReturn()
		      .getResponse()
		      .getContentAsString();
		return ((Number) JsonPath.read(body, "$.content[0].id")).longValue();
	}

	/** The {@code imageUrl} of {@code postId} as {@code viewer} sees it in the post JSON. */
	private String imageUrlOf(AppUser viewer, long postId) throws Exception {
		String body = mvc.perform(getAs(viewer, API + "/posts/get-by-id/" + postId))
		      .andExpect(status().isOk())
		      .andReturn()
		      .getResponse()
		      .getContentAsString();
		return JsonPath.read(body, "$.imageUrl");
	}

	/** {@code user}'s own {@code profilePictureUrl}, from {@code GET /users/me}. */
	private String avatarUrlOf(AppUser user) throws Exception {
		String body = mvc.perform(getAs(user, API + "/users/me"))
		      .andExpect(status().isOk())
		      .andReturn()
		      .getResponse()
		      .getContentAsString();
		return JsonPath.read(body, "$.profilePictureUrl");
	}

	/** The avatar's object key stored on the user row. */
	private String avatarKeyOf(AppUser user) {
		return jdbc.queryForObject("SELECT profile_picture_key FROM app_users WHERE id = ?", String.class,
		      user.getId());
	}

	/** The object key stored on the post row. */
	private String imageKeyOf(long postId) {
		return jdbc.queryForObject("SELECT image_key FROM posts WHERE id = ?", String.class, postId);
	}

	/** A multipart part whose client content type says nothing about what it is. */
	private static MockMultipartFile file(String part, String fileName, byte[] bytes) {
		return new MockMultipartFile(part, fileName, "application/octet-stream", bytes);
	}

	/** A real 2×2 image in {@code format} ("png", "gif"), written by {@code ImageIO}. */
	private static byte[] image(String format) throws IOException {
		BufferedImage pixels = new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB);
		pixels.setRGB(0, 0, 0x3366CC);
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		assertThat(ImageIO.write(pixels, format, out)).isTrue();
		return out.toByteArray();
	}
}
