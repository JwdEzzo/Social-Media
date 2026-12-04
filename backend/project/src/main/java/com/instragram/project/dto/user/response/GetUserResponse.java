package com.instragram.project.dto.user.response;

import com.instragram.project.enums.AccountStatus;
import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * A user as anyone may see them. Keep private fields (email) out; the caller's
 * own account uses {@link GetCurrentUserResponse}. No posts either: they would
 * bypass the private-account check.
 * <p>
 * {@code Long} id <br>
 * {@code String} username <br>
 * {@code String} bioText <br>
 * {@code String} profilePictureUrl <br>
 * {@code AccountStatus} accountStatus <br>
 * {@code LocalDateTime} createdAt <br>
 * {@code LocalDateTime} updatedAt <br>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class GetUserResponse {

	private Long id;
	private String username;
	private String bioText;
	private String profilePictureUrl;
	private AccountStatus accountStatus;
	private LocalDateTime createdAt;
	private LocalDateTime updatedAt;
}
