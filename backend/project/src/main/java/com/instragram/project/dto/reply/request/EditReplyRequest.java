package com.instragram.project.dto.reply.request;

import com.instragram.project.dto.TextLimits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * {@code String} content <br>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class EditReplyRequest {

   @NotBlank(message = "Reply content is required")
   @Size(max = TextLimits.MAX_TEXT, message = "Reply must be at most 255 characters")
   private String content;
}
