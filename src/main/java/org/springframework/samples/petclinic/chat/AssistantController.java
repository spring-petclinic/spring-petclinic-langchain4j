package org.springframework.samples.petclinic.chat;

import dev.langchain4j.model.moderation.ModerationModel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@RestController
class AssistantController {

	private static final Logger LOGGER = LoggerFactory.getLogger(AssistantController.class);

	static final String MODERATION_BLOCKED_MESSAGE = "I can't process this message. Please rephrase it or contact the clinic directly.";

	static final String CHAT_ERROR_MESSAGE = "I can't answer right now. Please try again later.";

	private final Assistant assistant;

	private final ObjectProvider<ModerationModel> moderationModelProvider;

	private final ExecutorService nonBlockingService = Executors.newCachedThreadPool();

	AssistantController(Assistant assistant, ObjectProvider<ModerationModel> moderationModelProvider) {
		this.assistant = assistant;
		this.moderationModelProvider = moderationModelProvider;
	}

	// Using the POST method due to chat memory capabilities
	@PostMapping(value = "/chat/{user}")
	public SseEmitter chat(@PathVariable UUID user, @RequestBody String query) {
		SseEmitter emitter = new SseEmitter();
		nonBlockingService.execute(() -> {
			if (isFlagged(query)) {
				LOGGER.warn("Message from user {} was flagged by the moderation model", user);
				sendMessageAndComplete(emitter, MODERATION_BLOCKED_MESSAGE);
				return;
			}

			try {
				streamAnswer(user, query, emitter);
			}
			catch (Exception e) {
				// Retrieval augmentation runs before the TokenStream is returned: its
				// failures are thrown here and never reach the onError callback
				LOGGER.error("Unable to start the chat", e);
				sendMessageAndComplete(emitter, CHAT_ERROR_MESSAGE);
			}
		});
		return emitter;
	}

	private void streamAnswer(UUID user, String query, SseEmitter emitter) {
		assistant.chat(user, query).onPartialResponse(message -> {
			try {
				sendMessage(emitter, message);
			}
			catch (IOException e) {
				LOGGER.error("Error while writing next token", e);
				emitter.completeWithError(e);
			}
		}).onCompleteResponse(token -> emitter.complete()).onError(error -> {
			LOGGER.error("Unexpected chat error", error);
			try {
				sendMessage(emitter, error.getMessage());
			}
			catch (IOException e) {
				LOGGER.error("Error while writing next token", e);
			}
			emitter.completeWithError(error);
		}).start();
	}

	/**
	 * Moderation is optional: it is skipped when the LLM provider has no
	 * {@link ModerationModel}, and a moderation failure does not block the chat.
	 */
	private boolean isFlagged(String query) {
		ModerationModel moderationModel = this.moderationModelProvider.getIfAvailable();
		if (moderationModel == null) {
			return false;
		}
		try {
			return moderationModel.moderate(query).content().flagged();
		}
		catch (Exception e) {
			LOGGER.warn("Moderation unavailable, message not checked", e);
			return false;
		}
	}

	private static void sendMessageAndComplete(SseEmitter emitter, String message) {
		try {
			sendMessage(emitter, message);
			emitter.complete();
		}
		catch (IOException | IllegalStateException e) {
			// IllegalStateException: the request has already timed out
			LOGGER.error("Error while writing message", e);
			emitter.completeWithError(e);
		}
	}

	private static void sendMessage(SseEmitter emitter, String message) throws IOException {
		emitter.send(SseEmitter.event().data(Map.of("t", message), MediaType.APPLICATION_JSON));
	}

}
