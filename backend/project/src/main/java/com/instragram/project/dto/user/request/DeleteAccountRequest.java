package com.instragram.project.dto.user.request;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Sent as a body rather than a query parameter, so the password stays out of
 * access logs and browser history.
 * <p>
 * {@code String} password <br>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DeleteAccountRequest {

	@NotBlank(message = "Password is required to delete your account")
	private String password;

}
