package com.instragram.project.dto.comment.request;

import com.instragram.project.dto.TextLimits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * {@code String} content <br>
 * {@code Long} postId <br>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class WriteCommentRequest {

	@NotBlank(message = "Content is required")
	@Size(max = TextLimits.MAX_TEXT, message = "Comment must be at most 255 characters")
	private String content;

	// @NotNull, not @NotBlank: @NotBlank only works on text and would crash on a
	// Long
	@NotNull(message = "Post ID is required")
	private Long postId;

	// VERY IMPORTANT !!!!!!!!!!!
	// Regarding the appUser field:
	// The authenticated user ID should come from security context
}
