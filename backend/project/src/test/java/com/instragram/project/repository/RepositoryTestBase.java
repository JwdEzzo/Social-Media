package com.instragram.project.repository;

import com.instragram.project.enums.AccountStatus;
import com.instragram.project.enums.FollowRequestStatus;
import com.instragram.project.model.AppUser;
import com.instragram.project.model.Comment;
import com.instragram.project.model.CommentReply;
import com.instragram.project.model.Follow;
import com.instragram.project.model.FollowRequest;
import com.instragram.project.model.Post;
import com.instragram.project.model.PostLike;
import com.instragram.project.model.PostSave;
import com.instragram.project.support.SharedPostgres;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Shared setup for repository tests: a real Postgres 17 in Docker, not H2. The queries worth
 * testing are Postgres-specific (native {@code INSERT ... ON CONFLICT DO NOTHING}, a partial
 * unique index), which H2 would fake or reject.
 *
 * <p>
 * <b>Container.</b> {@link SharedPostgres} holds the one container for the whole JVM, shared with
 * the integration tests; its Javadoc explains why it is a static singleton and not a JUnit
 * {@code @Container} field, and why each base refers to it from its own
 * {@code @ServiceConnection} field. That field points the datasource at it, overriding the dev DB
 * URL from {@code application.properties} / {@code .env}.
 *
 * <p>
 * <b>Schema.</b> Matches dev/prod: Hibernate builds the tables from the entities
 * ({@code create-drop}), then {@code schema-extras.sql} adds what Hibernate cannot express (the
 * partial index from V2). The properties live in {@code schema-test.properties}, shared with
 * {@code IntegrationTestBase} so both contexts build the same schema. {@link SchemaParityTest}
 * checks the result.
 *
 * <p>
 * <b>Transactions.</b> {@code @DataJpaTest} wraps each test in a transaction that rolls back, so
 * tests don't see each other's rows. Sequences don't roll back: read ids from persisted entities,
 * never assume a value.
 *
 * <p>
 * <b>Arrange with {@link #em}, then {@code flush()} + {@code clear()} before acting.</b> Without
 * the clear, a repository read can be answered from the persistence context, so a broken query
 * still "finds" the entities the test just persisted. The same applies after a
 * {@code @Modifying} query: those bypass the persistence context, so stale entities would hide
 * the change.
 *
 * <p>
 * <b>{@code @PrePersist} overwrites fixture values.</b> {@code AppUser} forces
 * {@code accountStatus = PUBLIC}, {@code FollowRequest} forces {@code status = PENDING}, and most
 * entities force {@code createdAt = now()}. To get a PRIVATE user, an ACCEPTED request or a fixed
 * timestamp, persist first and set the field afterwards; the flush writes it as an UPDATE.
 */
@DataJpaTest
@TestPropertySource(locations = "classpath:schema-test.properties")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
public abstract class RepositoryTestBase {

	/** The JVM-wide container; see {@link SharedPostgres} for why it is wired this way. */
	@ServiceConnection
	static final PostgreSQLContainer<?> POSTGRES = SharedPostgres.POSTGRES;

	@Autowired
	protected TestEntityManager em;

	/** For reading columns no entity getter exposes cheaply, and for rows with forced ids. */
	@Autowired
	protected JdbcTemplate jdbc;

	/**
	 * Persists a PUBLIC user. The username must be 8+ characters: Bean Validation runs on persist and
	 * AppUser has @Size(min = 8). Email is derived from it to satisfy the unique column.
	 */
	protected AppUser user(String username) {
		AppUser u = new AppUser();
		u.setUsername(username);
		u.setEmail(username + "@test.local");
		u.setPassword("password");
		return em.persist(u);
	}

	/**
	 * Turns a persisted user PRIVATE. A separate step because AppUser's @PrePersist forces PUBLIC;
	 * the next flush writes it.
	 */
	protected AppUser makePrivate(AppUser u) {
		u.setAccountStatus(AccountStatus.PRIVATE);
		return u;
	}

	/** Persists a post by {@code owner}. */
	protected Post post(AppUser owner, String description) {
		Post p = new Post();
		p.setAppUser(owner);
		p.setDescription(description);
		return em.persist(p);
	}

	/** Persists a comment by {@code author} on {@code post}. */
	protected Comment comment(AppUser author, Post post) {
		Comment c = new Comment();
		c.setAppUser(author);
		c.setPost(post);
		c.setContent("comment"); // @NotBlank
		return em.persist(c);
	}

	/** Persists a reply by {@code author} to {@code comment}. */
	protected CommentReply reply(AppUser author, Comment comment) {
		CommentReply r = new CommentReply();
		r.setAppUser(author);
		r.setComment(comment);
		r.setContent("reply"); // @NotBlank
		return em.persist(r);
	}

	/** Persists {@code user} liking {@code post}. */
	protected PostLike like(AppUser user, Post post) {
		PostLike l = new PostLike();
		l.setAppUser(user);
		l.setPost(post);
		return em.persist(l);
	}

	/** Persists {@code user} saving {@code post}. */
	protected PostSave save(AppUser user, Post post) {
		PostSave s = new PostSave();
		s.setAppUser(user);
		s.setPost(post);
		return em.persist(s);
	}

	/** Persists {@code follower} following {@code following}. */
	protected Follow follow(AppUser follower, AppUser following) {
		Follow f = new Follow();
		f.setFollower(follower);
		f.setFollowing(following);
		return em.persist(f);
	}

	/** Persists a PENDING follow request from {@code requester} to {@code target}. */
	protected FollowRequest pendingRequest(AppUser requester, AppUser target) {
		FollowRequest r = new FollowRequest();
		r.setRequester(requester);
		r.setTarget(target);
		return em.persist(r);
	}

	/**
	 * Persists a follow request with {@code status}. Set after persist because @PrePersist forces
	 * PENDING.
	 */
	protected FollowRequest request(AppUser requester, AppUser target, FollowRequestStatus status) {
		FollowRequest r = pendingRequest(requester, target);
		r.setStatus(status);
		// IDENTITY ids make persist() INSERT at once, so the row is briefly PENDING. Flush the
		// status UPDATE now: a later pendingRequest() for the same pair would otherwise hit
		// uq_pending_follow_request before this row stops being PENDING.
		em.flush();
		return r;
	}

	/** Clears the persistence context after writing pending changes, so the next read hits SQL. */
	protected void flushAndClear() {
		em.flush();
		em.clear();
	}
}
