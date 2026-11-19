package com.instragram.project.dto.post.request;

import com.instragram.project.dto.TextLimits;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.web.multipart.MultipartFile;

/**
 * {@code String} description <br>
 * {@code MultipartFile} image <br>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class EditPostWithUploadRequest {

	@Size(max = TextLimits.MAX_TEXT, message = "Caption must be at most 255 characters")
	private String description;
	private MultipartFile image;
}
