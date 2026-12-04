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
	 * A field named isRead would be serialized as "read". Named "read", it forms
	 * one property with Lombok's isRead(), and @JsonProperty sends "isRead".
	 */
	@JsonProperty("isRead")
	private boolean read;

	private LocalDateTime createdAt;

}
