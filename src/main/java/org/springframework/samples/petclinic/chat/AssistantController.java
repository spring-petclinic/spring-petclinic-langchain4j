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
				try {
					sendMessage(emitter, MODERATION_BLOCKED_MESSAGE);
					emitter.complete();
				}
				catch (IOException e) {
					LOGGER.error("Error while writing moderation message", e);
					emitter.completeWithError(e);
				}
				return;
			}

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
		});
		return emitter;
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

	private static void sendMessage(SseEmitter emitter, String message) throws IOException {
		emitter.send(SseEmitter.event().data(Map.of("t", message), MediaType.APPLICATION_JSON));
	}

}
