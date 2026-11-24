package com.instragram.project.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.instragram.project.model.AppUser;
import com.jayway.jsonpath.JsonPath;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Post images and profile pictures from upload to the bytes the image endpoints serve.
 *
 * <p>
 * <b>Why the whole stack.</b> {@code ImageUploadValidatorTest} proves Tika's detection on byte
 * arrays and {@code PostServiceTest} / {@code AppUserServiceTest} see the validator and
 * repositories as mocks. Neither shows the bytes surviving the multipart parse, the
 * {@code bytea} column and the {@code Resource} response unchanged, or a rejected file rolling
 * back what the same transaction already changed.
 *
 * <p>
 * Every file is sent with the client content type {@code application/octet-stream}, so a stored
 * {@code image/png} can only have come from the bytes (B23: the type is detected, never taken
 * from the client). The images are real ones written by {@code ImageIO}, a few dozen bytes each.
 *
 * <p>
 * <b>Not here:</b> the 413 for a file over {@code max-file-size}. MockMvc builds the multipart
 * request itself and never runs the container's size check, and a {@code RANDOM_PORT} test would
 * start a second context. {@code GlobalExceptionHandlerTest.maxUploadSize_returns413NamingConfiguredLimit}
 * covers the mapping.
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
	 * alice uploads a PNG as a new post: the image endpoint returns the identical bytes with
	 * {@code Content-Type: image/png}. Catches bytes altered on the way in or out and a content type
	 * taken from the client (it sent {@code application/octet-stream}).
	 */
	@Test
	void uploadedPng_isServedBackByteForByte_withTheDetectedType() throws Exception {
		byte[] png = image("png");

		createPost(alice, "a lake at dawn", file("image", "lake.png", png)).andExpect(status().isNoContent());
		long postId = onlyPostId(alice);

		mvc.perform(getAs(null, API + "/posts/image/" + postId))
		   .andExpect(status().isOk())
		   .andExpect(content().contentType("image/png"))
		   .andExpect(content().bytes(png));
	}

	/**
	 * A text file named {@code lake.png} is refused with 400 and leaves neither a post nor an
	 * image row. Catches validation by file name, and a post saved before its image is checked
	 * (an image-less post would 404 in every grid). The row counts are what the 400 can't show.
	 */
	@Test
	void textFileNamedPng_is400_andLeavesNoPost() throws Exception {
		byte[] text = "just some text, not a picture".getBytes(StandardCharsets.UTF_8);

		createPost(alice, "not really", file("image", "lake.png", text))
		                                                                .andExpect(status().isBadRequest())
		                                                                .andExpect(
		                                                                      jsonPath("$.message").value(NOT_AN_IMAGE));

		assertThat(count("SELECT count(*) FROM posts")).isZero();
		assertThat(count("SELECT count(*) FROM post_images")).isZero();
	}

	/**
	 * alice edits her post with a GIF: the caption changes, the image endpoint now serves the GIF
	 * as {@code image/gif}, and the post still has one {@code post_images} row, the same one,
	 * updated in place. Catches an edit that inserts a second row (the unique {@code post_id} would
	 * turn it into a 500) or keeps serving the old bytes.
	 */
	@Test
	void editWithNewImage_replacesItInPlace() throws Exception {
		createPost(alice, "a lake at dawn", file("image", "lake.png", image("png"))).andExpect(status().isNoContent());
		long postId = onlyPostId(alice);
		long imageRowId = jdbc.queryForObject("SELECT id FROM post_images WHERE post_id = ?", Long.class, postId);
		byte[] gif = image("gif");

		editPost(alice, postId, "a lake at dusk", file("image", "dusk.gif", gif)).andExpect(status().isNoContent());

		mvc.perform(getAs(alice, API + "/posts/get-by-id/" + postId))
		   .andExpect(jsonPath("$.description").value("a lake at dusk"));
		mvc.perform(getAs(null, API + "/posts/image/" + postId))
		   .andExpect(content().contentType("image/gif"))
		   .andExpect(content().bytes(gif));
		assertThat(count("SELECT count(*) FROM post_images WHERE post_id = ?", postId)).isEqualTo(1);
		assertThat(jdbc.queryForObject("SELECT id FROM post_images WHERE post_id = ?", Long.class, postId)).isEqualTo(
		      imageRowId);
	}

	/**
	 * An edit with a new caption and a rejected file is refused with 400, and the caption is
	 * <b>not</b> changed either. Catches a caption change that commits even though its request
	 * failed.
	 *
	 * <p>
	 * <b>Why the whole stack.</b> {@code updatePostWithUpload} sets the new description on the
	 * managed post before {@code applyImage} rejects the file. Only the rollback of the
	 * {@code @Transactional} method (the {@code BadRequestException} is unchecked) stops that change
	 * from being flushed. The service test with mocked repositories has no transaction to roll back.
	 */
	@Test
	void editWithRejectedImage_rollsBackTheCaptionToo() throws Exception {
		byte[] png = image("png");
		createPost(alice, "a lake at dawn", file("image", "lake.png", png)).andExpect(status().isNoContent());
		long postId = onlyPostId(alice);

		editPost(alice, postId, "a lake at dusk",
		      file("image", "dusk.png", "<html>not an image</html>".getBytes(StandardCharsets.UTF_8)))
		                                                                                              .andExpect(
		                                                                                                    status().isBadRequest())
		                                                                                              .andExpect(jsonPath(
		                                                                                                    "$.message").value(
		                                                                                                          NOT_AN_IMAGE));

		mvc.perform(getAs(alice, API + "/posts/get-by-id/" + postId))
		   .andExpect(jsonPath("$.description").value("a lake at dawn"));
		mvc.perform(getAs(null, API + "/posts/image/" + postId)).andExpect(content().bytes(png));
	}

	/**
	 * alice uploads a profile picture, then replaces it: the preview serves the new bytes and type,
	 * she has exactly one {@code profile_pictures} row, and her account is flagged as having one.
	 * Catches a replace that adds a row (the unique {@code app_user_id} would make it a 500), a
	 * preview still serving the first picture, and a missing flag (the frontend shows the default
	 * avatar without it).
	 */
	@Test
	void profilePicture_uploadThenReplace_keepsOneRow_andThePreviewServesTheNewOne() throws Exception {
		// step: first picture
		updateProfilePicture(alice, file("profileImage", "me.png", image("png"))).andExpect(status().isNoContent());
		mvc.perform(getAs(null, API + "/users/id/" + alice.getId() + "/profile-image/preview"))
		   .andExpect(content().contentType("image/png"));

		// step: replace it
		byte[] gif = image("gif");
		updateProfilePicture(alice, file("profileImage", "me.gif", gif)).andExpect(status().isNoContent());

		mvc.perform(getAs(null, API + "/users/id/" + alice.getId() + "/profile-image/preview"))
		   .andExpect(status().isOk())
		   .andExpect(content().contentType("image/gif"))
		   .andExpect(content().bytes(gif));
		assertThat(count("SELECT count(*) FROM profile_pictures WHERE app_user_id = ?", alice.getId())).isEqualTo(1);
		assertThat(jdbc.queryForObject("SELECT has_profile_picture FROM app_users WHERE id = ?", Boolean.class,
		      alice.getId())).isTrue();
	}

	private ResultActions createPost(AppUser owner, String description, MockMultipartFile image) throws Exception {
		return mvc.perform(multipart(API + "/posts/upload").file(image)
		                                                   .param("description", description)
		                                                   .header(HttpHeaders.AUTHORIZATION, bearer(owner)));
	}

	private ResultActions editPost(AppUser owner, long postId, String description, MockMultipartFile image)
	      throws Exception {
		return mvc.perform(multipart(HttpMethod.PUT, API + "/posts/edit-with-upload/" + postId).file(image)
		                                                                                       .param("description",
		                                                                                             description)
		                                                                                       .header(
		                                                                                             HttpHeaders.AUTHORIZATION,
		                                                                                             bearer(owner)));
	}

	private ResultActions updateProfilePicture(AppUser user, MockMultipartFile image) throws Exception {
		return mvc.perform(
		      multipart(HttpMethod.PUT, API + "/users/username/" + user.getUsername() + "/update-profile-upload")
		                                                                                                         .file(image)
		                                                                                                         .header(
		                                                                                                               HttpHeaders.AUTHORIZATION,
		                                                                                                               bearer(
		                                                                                                                     user)));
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
