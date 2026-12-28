package org.springframework.samples.petclinic.chat;

import dev.langchain4j.model.moderation.Moderation;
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

	static final String MODERATION_BLOCKED_MESSAGE = "**Your message violates our content policy and cannot be processed.** Please keep the conversation respectful.";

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
			ModerationModel moderationModel = this.moderationModelProvider.getIfAvailable();
			if (moderationModel != null) {
				Moderation moderation;
				try {
					moderation = moderationModel.moderate(query).content();
				}
				catch (Exception e) {
					LOGGER.error("Unexpected moderation error", e);
					try {
						sendMessage(emitter, "Content moderation is temporarily unavailable. Please try again later.");
					}
					catch (IOException ioException) {
						LOGGER.error("Error while writing next token", ioException);
					}
					emitter.completeWithError(e);
					return;
				}
				if (moderation != null && moderation.flagged()) {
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

	private static void sendMessage(SseEmitter emitter, String message) throws IOException {
		emitter.send(SseEmitter.event().data(Map.of("t", message), MediaType.APPLICATION_JSON));
	}

}
