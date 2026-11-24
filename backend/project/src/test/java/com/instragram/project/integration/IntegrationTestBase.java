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
import com.instragram.project.support.SharedPostgres;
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
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Shared setup for the flow tests: the whole application ({@code @SpringBootTest}), real HTTP
 * requests through {@link MockMvc} with real JWTs, and the shared Postgres from
 * {@link SharedPostgres}. Each layer already has its own tests with the layers below it mocked;
 * these cover only what happens where the layers meet (transactions, the security chain against
 * real accounts, privacy through the real endpoints, delete ordering, multi-step stories).
 *
 * <p>
 * <b>One context for every class.</b> Every subclass must run with exactly this configuration. A
 * per-class {@code @MockitoBean}, {@code @TestPropertySource} or extra property builds a second
 * application context and pays a second startup. Nothing is mocked here; a case that needs a mock
 * belongs in a lower layer.
 *
 * <p>
 * <b>Properties.</b> The schema properties come from {@code schema-test.properties}, shared with
 * {@code RepositoryTestBase}: both contexts run {@code create-drop} against the same database, so
 * they must build the same schema. On top of that: a fixed {@code jwt.secret}, so the tests don't
 * depend on the {@code JWT_SECRET} env var; Spring Security logging at INFO (the main properties
 * set DEBUG, which logs every filter of every request); and the {@code test} profile, so a
 * {@code SPRING_PROFILES_ACTIVE=dev} or {@code prod} left in the shell or IDE can't switch on
 * {@code DataInitialization}'s seed data ({@code @Profile("dev")}) or the prod overrides.
 *
 * <p>
 * <b>No {@code @Transactional} on the tests.</b> A test transaction would wrap the services' own
 * transactions, so their commits and persistence-context behaviour (the very thing these tests
 * exist to see) would be hidden by a rollback at the end. Instead {@link #truncateAllTables()}
 * empties every table <i>before</i> each test, so a crashed test can't leak rows into the next
 * one. The table list is read from {@code information_schema}, so a new entity is covered without
 * touching this class. {@code RESTART IDENTITY} makes ids repeatable, but tests still read ids from
 * responses or fixtures and never assume a value.
 *
 * <p>
 * <b>Writes through {@link #jdbc} need a transaction.</b> The main properties set
 * {@code spring.datasource.hikari.auto-commit=false}. A bare {@code JdbcTemplate} statement then
 * runs in a transaction nobody commits, and Hikari rolls it back when the connection goes back to
 * the pool. Reads are fine; writes go through {@link #tx}.
 *
 * <p>
 * <b>The login throttle.</b> {@code AuthThrottle} is an in-memory singleton that lives as long as
 * the cached context: 10 sign-ups and 30 login attempts per IP per 15 minutes, and 5 failures per
 * IP + username. MockMvc sends every request from {@code 127.0.0.1}, so signing users up over HTTP
 * across the suite would start answering 429 after the tenth. So:
 * <ul>
 * <li>fixture users ({@link #givenUser}, {@link #givenPrivateUser}) are saved through
 * {@link AppUserRepository} with an encoded password, and their token comes straight from
 * {@link JwtService#generateToken}. Most flows start this way;</li>
 * <li>tests that are <i>about</i> sign-up or login go over HTTP from their own address,
 * {@code .with(fromIp(nextIp()))}, so no two tests share a throttle bucket.</li>
 * </ul>
 *
 * <p>
 * <b>Content fixtures</b> ({@link #givenPost}, {@link #givenComment}, {@link #givenFollow}, ...)
 * save rows straight through the repositories, with no visibility or ownership checks and no
 * notifications. They set up the state a flow starts from; the flow itself then acts over HTTP.
 * A fixture like on a private post is fine as an arrangement ("liked while the account was
 * public").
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

	/** For the few test-side writes; see the class Javadoc on auto-commit. */
	@Autowired
	protected TransactionTemplate tx;

	@Autowired
	protected AppUserRepository appUserRepository;

	@Autowired
	protected JwtService jwtService;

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

	@BeforeEach
	void truncateAllTables() {
		List<String> tables = jdbc.queryForList("""
		      SELECT quote_ident(table_name) FROM information_schema.tables
		      WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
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

	/** Saves a recent search by {@code user} (in a transaction; see the class Javadoc). */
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

	/** A GET to {@code url} as {@code user}, or anonymous (no header) when {@code user} is null. */
	protected MockHttpServletRequestBuilder getAs(AppUser user, String url) {
		MockHttpServletRequestBuilder request = MockMvcRequestBuilders.get(url);
		return user == null ? request : request.header(HttpHeaders.AUTHORIZATION, bearer(user));
	}

	/** A remote address no other request in this JVM has used, for a fresh throttle bucket. */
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
