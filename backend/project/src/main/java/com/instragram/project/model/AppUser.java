package com.instragram.project.model;

import com.instragram.project.enums.AccountStatus;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.LocalDateTime;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

@NoArgsConstructor
@AllArgsConstructor
@Getter
@Setter
@Entity
@Table(name = "app_users")
@ToString(exclude = {"posts", "comments", "likes"}) // Exclude collections to prevent circular reference
public class AppUser {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Email(message = "Email is not valid")
	@NotBlank(message = "Email is required")
	@Column(nullable = false, unique = true)
	private String email;

	@NotBlank(message = "Username is required")
	@Size(min = 8, message = "Username must be at least 8 characters long")
	@Column(nullable = false, unique = true)
	private String username;

	@NotBlank(message = "Password is required")
	@Size(min = 8, message = "Username must be at least 8 characters long")
	private String password;

	private String bioText;

	@Column(name = "has_profile_picture", nullable = false, columnDefinition = "boolean default false")
	private boolean hasProfilePicture;

	private LocalDateTime createdAt;

	private LocalDateTime updatedAt;

	@Column(name = "account_status")
	@Enumerated(EnumType.STRING)
	private AccountStatus accountStatus;

	// Copied into every JWT as the "ver" claim. Bumping it (on a password change)
	// makes every token issued before that point invalid. The column default lets
	// ddl-auto add it to existing rows.
	@Column(name = "token_version", nullable = false, columnDefinition = "integer default 0")
	private int tokenVersion;

	@OneToMany(mappedBy = "appUser", cascade = CascadeType.ALL)
	private List<Post> posts;

	@OneToMany(mappedBy = "appUser", cascade = CascadeType.ALL)
	private List<Comment> comments;

	@OneToMany(mappedBy = "appUser", cascade = CascadeType.ALL)
	private List<PostLike> likes;

	@PrePersist
	public void onCreate() {
		createdAt = LocalDateTime.now();
		accountStatus = AccountStatus.PUBLIC;
	}
}
