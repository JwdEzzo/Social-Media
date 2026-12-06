package com.instragram.project.integration;

import com.instragram.project.enums.AccountStatus;
import com.instragram.project.enums.NotificationType;
import com.instragram.project.model.AppUser;
import com.instragram.project.model.Comment;
import com.instragram.project.model.CommentLike;
import com.instragram.project.model.CommentReply;
import com.instragram.project.model.CommentReplyLike;
import com.instragram.project.model.Follow;
import com.instragram.project.model.FollowRequest;
import com.instragram.project.model.Notification;
import com.instragram.project.model.Post;
import com.instragram.project.model.PostImage;
import com.instragram.project.model.PostLike;
import com.instragram.project.model.PostSave;
import com.instragram.project.model.ProfilePicture;
import com.instragram.project.repository.AppUserRepository;
import com.instragram.project.repository.CommentLikeRepository;
import com.instragram.project.repository.CommentReplyLikeRepository;
import com.instragram.project.repository.CommentReplyRepository;
import com.instragram.project.repository.CommentRepository;
import com.instragram.project.repository.FollowRepository;
import com.instragram.project.repository.FollowRequestRepository;
import com.instragram.project.repository.NotificationRepository;
import com.instragram.project.repository.PostImageRepository;
import com.instragram.project.repository.PostLikeRepository;
import com.instragram.project.repository.PostRepository;
import com.instragram.project.repository.PostSaveRepository;
import com.instragram.project.repository.ProfilePictureRepository;
import com.instragram.project.security.jwt.JwtService;
import com.instragram.project.storage.ImageStorage;
import com.instragram.project.support.SharedMinio;
import com.instragram.project.support.SharedPostgres;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * The whole application, real JWTs and the shared Postgres. Keep every subclass on exactly this
 * config: a per-class mock or property starts a second context. No {@code @Transactional}, as it
 * would hide the services' commits, so tables are truncated before each test instead.
 */
@SpringBootTest(properties = { //
      // base64 of 32 fixed bytes; test-only, signs nothing outside this JVM
      "jwt.secret=aW50ZWdyYXRpb24tdGVzdC1zZWNyZXQtMzItYnl0ZXMhIQ==", //
      "logging.level.org.springframework.security=INFO" //
})
@TestPropertySource(locations = "classpath:schema-test.properties")
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class IntegrationTestBase {

	/** The JVM-wide container; see {@link SharedPostgres} for why it is wired this way. */
	@ServiceConnection
	static final PostgreSQLContainer<?> POSTGRES = SharedPostgres.POSTGRES;

	/** Points {@code app.storage.*} at the JVM-wide MinIO; see {@link SharedMinio}. */
	@DynamicPropertySource
	static void storage(DynamicPropertyRegistry registry) {
		registry.add("app.storage.endpoint", SharedMinio.MINIO::getS3URL);
		registry.add("app.storage.public-endpoint", SharedMinio.MINIO::getS3URL);
		registry.add("app.storage.bucket", () -> SharedMinio.BUCKET);
		registry.add("app.storage.access-key", SharedMinio.MINIO::getUserName);
		registry.add("app.storage.secret-key", SharedMinio.MINIO::getPassword);
	}

	private static final HttpClient HTTP = HttpClient.newHttpClient();

	/** The password every fixture user has, for tests that log a fixture user in over HTTP. */
	protected static final String PASSWORD = "password123";

	private static final AtomicInteger IP_COUNTER = new AtomicInteger();

	/**
	 * BCrypt at strength 12 costs about a quarter of a second per hash. Every fixture user shares
	 * {@link #PASSWORD}, so it is hashed once per JVM and reused.
	 */
	private static String encodedPassword;

	@Autowired
	protected MockMvc mvc;

	/** For checking rows the API doesn't expose (counts after a delete, timestamps, notifications). */
	@Autowired
	protected JdbcTemplate jdbc;

	/** Writes need this: auto-commit is off, so a bare {@link #jdbc} write is rolled back. */
	@Autowired
	protected TransactionTemplate tx;

	@Autowired
	protected AppUserRepository appUserRepository;

	@Autowired
	protected JwtService jwtService;

	/** The real S3 storage, backed by {@link SharedMinio}. */
	@Autowired
	protected ImageStorage imageStorage;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private PostRepository postRepository;

	@Autowired
	private PostImageRepository postImageRepository;

	@Autowired
	private ProfilePictureRepository profilePictureRepository;

	@Autowired
	private CommentRepository commentRepository;

	@Autowired
	private CommentReplyRepository commentReplyRepository;

	@Autowired
	private FollowRepository followRepository;

	@Autowired
	private FollowRequestRepository followRequestRepository;

	@Autowired
	private PostLikeRepository postLikeRepository;

	@Autowired
	private PostSaveRepository postSaveRepository;

	@Autowired
	private CommentLikeRepository commentLikeRepository;

	@Autowired
	private CommentReplyLikeRepository commentReplyLikeRepository;

	@Autowired
	private NotificationRepository notificationRepository;

	/**
	 * Keeps Flyway's history: emptied, it would make the next context to start (the repository tests
	 * share the database) find tables but no history and fail to migrate.
	 */
	@BeforeEach
	void truncateAllTables() {
		List<String> tables = jdbc.queryForList("""
		      SELECT quote_ident(table_name) FROM information_schema.tables
		      WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
		        AND table_name <> 'flyway_schema_history'
		      """, String.class);
		tx.executeWithoutResult(status -> jdbc.execute(
		      "TRUNCATE " + String.join(", ", tables) + " RESTART IDENTITY CASCADE"));
	}

	/**
	 * Saves a PUBLIC user with password {@link #PASSWORD}. The username must be 8+ characters
	 * ({@code @Size(min = 8)} on AppUser); the email is derived from it.
	 */
	protected AppUser givenUser(String username) {
		return givenUser(username, username + "@test.local");
	}

	/** {@link #givenUser(String)} with an explicit email, for a second account reusing a name. */
	protected AppUser givenUser(String username, String email) {
		if (encodedPassword == null) {
			encodedPassword = passwordEncoder.encode(PASSWORD);
		}
		AppUser user = new AppUser();
		user.setUsername(username);
		user.setEmail(email);
		user.setPassword(encodedPassword);
		return appUserRepository.save(user);
	}

	/**
	 * Saves a PRIVATE user. Two saves because AppUser's {@code @PrePersist} forces PUBLIC on
	 * insert.
	 */
	protected AppUser givenPrivateUser(String username) {
		AppUser user = givenUser(username);
		user.setAccountStatus(AccountStatus.PRIVATE);
		return appUserRepository.save(user);
	}

	/** Saves a post by {@code owner}, without an image. */
	protected Post givenPost(AppUser owner, String description) {
		Post post = new Post();
		post.setAppUser(owner);
		post.setDescription(description);
		return postRepository.save(post);
	}

	/** Stores {@code bytes} as {@code post}'s image. */
	protected PostImage givenPostImage(Post post, byte[] bytes, String contentType) {
		PostImage image = new PostImage();
		image.setPost(post);
		image.setImageData(bytes);
		image.setImageName("image");
		image.setImageType(contentType);
		image.setImageSize((long) bytes.length);
		return postImageRepository.save(image);
	}

	/** Stores {@code bytes} as {@code user}'s profile picture. */
	protected ProfilePicture givenProfilePicture(AppUser user, byte[] bytes, String contentType) {
		ProfilePicture picture = new ProfilePicture();
		picture.setAppUser(user);
		picture.setImageData(bytes);
		picture.setImageName("avatar");
		picture.setImageType(contentType);
		picture.setImageSize((long) bytes.length);
		return profilePictureRepository.save(picture);
	}

	/** Saves a comment by {@code author} on {@code post}. */
	protected Comment givenComment(AppUser author, Post post, String content) {
		Comment comment = new Comment();
		comment.setAppUser(author);
		comment.setPost(post);
		comment.setContent(content);
		return commentRepository.save(comment);
	}

	/** Saves a reply by {@code author} to {@code comment}. */
	protected CommentReply givenReply(AppUser author, Comment comment, String content) {
		CommentReply reply = new CommentReply();
		reply.setAppUser(author);
		reply.setComment(comment);
		reply.setContent(content);
		return commentReplyRepository.save(reply);
	}

	/** Saves {@code follower} following {@code following}. */
	protected Follow givenFollow(AppUser follower, AppUser following) {
		Follow follow = new Follow();
		follow.setFollower(follower);
		follow.setFollowing(following);
		return followRepository.save(follow);
	}

	/** Saves a PENDING follow request ({@code @PrePersist} forces PENDING). */
	protected FollowRequest givenPendingRequest(AppUser requester, AppUser target) {
		FollowRequest request = new FollowRequest();
		request.setRequester(requester);
		request.setTarget(target);
		return followRequestRepository.save(request);
	}

	/** Saves {@code user} liking {@code post}. */
	protected PostLike givenPostLike(AppUser user, Post post) {
		PostLike like = new PostLike();
		like.setAppUser(user);
		like.setPost(post);
		return postLikeRepository.save(like);
	}

	/** Saves {@code user} saving {@code post}. */
	protected PostSave givenPostSave(AppUser user, Post post) {
		PostSave save = new PostSave();
		save.setAppUser(user);
		save.setPost(post);
		return postSaveRepository.save(save);
	}

	/** Saves {@code user} liking {@code comment}. */
	protected CommentLike givenCommentLike(AppUser user, Comment comment) {
		CommentLike like = new CommentLike();
		like.setAppUser(user);
		like.setComment(comment);
		return commentLikeRepository.save(like);
	}

	/** Saves {@code user} liking {@code reply}. */
	protected CommentReplyLike givenReplyLike(AppUser user, CommentReply reply) {
		CommentReplyLike like = new CommentReplyLike();
		like.setAppUser(user);
		like.setCommentReply(reply);
		return commentReplyLikeRepository.save(like);
	}

	/**
	 * Saves a notification as the services would create it ({@code entityId} is the post, comment
	 * or reply id for those types, null for follow types).
	 */
	protected Notification givenNotification(AppUser recipient, AppUser sender, NotificationType type, Long entityId) {
		Notification notification = new Notification();
		notification.setRecipient(recipient);
		notification.setSender(sender);
		notification.setNotificationType(type);
		notification.setEntityId(entityId);
		return notificationRepository.save(notification);
	}

	/** Saves a recent search by {@code user}, through {@link #tx}. */
	protected void givenRecentSearch(AppUser user, String term) {
		tx.executeWithoutResult(status -> jdbc.update(
		      "INSERT INTO recent_searches (app_user_id, search_term, created_at) VALUES (?, ?, now())", user.getId(),
		      term));
	}

	/**
	 * The {@code Authorization} header value for {@code user}. Signed with the user's current token
	 * version, so it is valid until the version is bumped (credentials change) or the account goes.
	 */
	protected String bearer(AppUser user) {
		return "Bearer " + jwtService.generateToken(user);
	}

	/** {@code SELECT count(*)} style query through {@link #jdbc}, for row checks after a flow. */
	protected long count(String sql, Object... args) {
		return jdbc.queryForObject(sql, Long.class, args);
	}

	/**
	 * Notification rows from {@code sender} to {@code recipient} of {@code type} (a
	 * {@code NotificationType} name; the column holds the enum name).
	 */
	protected long notifications(AppUser recipient, AppUser sender, String type) {
		return count(
		      "SELECT count(*) FROM notification WHERE recipient_id = ? AND sender_id = ? AND notification_type = ?",
		      recipient.getId(), sender.getId(), type);
	}

	/** Whether the bucket holds {@code key}. */
	protected boolean storedObjectExists(String key) {
		return SharedMinio.exists(key);
	}

	/** A real HTTP GET, as a browser would load an image from a presigned URL. */
	protected HttpResponse<byte[]> fetch(String url) throws IOException, InterruptedException {
		return HTTP.send(HttpRequest.newBuilder(URI.create(url)).GET().build(), BodyHandlers.ofByteArray());
	}

	/** A GET to {@code url} as {@code user}, or anonymous (no header) when {@code user} is null. */
	protected MockHttpServletRequestBuilder getAs(AppUser user, String url) {
		MockHttpServletRequestBuilder request = MockMvcRequestBuilders.get(url);
		return user == null ? request : request.header(HttpHeaders.AUTHORIZATION, bearer(user));
	}

	/** A remote address no other request has used: the login throttle outlives single tests. */
	protected static String nextIp() {
		int n = IP_COUNTER.incrementAndGet();
		return "10.0." + (n / 250) + "." + (n % 250 + 1);
	}

	/** Sends the request from {@code ip} instead of MockMvc's fixed {@code 127.0.0.1}. */
	protected static RequestPostProcessor fromIp(String ip) {
		return request -> {
			request.setRemoteAddr(ip);
			return request;
		};
	}
}
