package com.instragram.project.dto.notification;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.instragram.project.dto.user.response.GetUserResponse;
import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * {@code Long} id <br>
 * {@code GetUserResponse} sender <br>
 * {@code String} notificationType <br>
 * {@code Long} entityId <br>
 * {@code boolean} read (JSON key "isRead") <br>
 * {@code LocalDateTime} createdAt <br>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class NotificationResponse {

	private Long id;

	private GetUserResponse sender;

	private String notificationType;

	private Long entityId;

	/*
	 * Named "read" so the Lombok getter isRead() and this field form one
	 * property; @JsonProperty sends it as "isRead", the key the frontend reads.
	 * A field named isRead would go out as "read" (B50).
	 */
	@JsonProperty("isRead")
	private boolean read;

	private LocalDateTime createdAt;

}
