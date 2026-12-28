package org.springframework.samples.petclinic.chat;

import dev.langchain4j.model.moderation.Moderation;
import dev.langchain4j.model.moderation.ModerationModel;
import dev.langchain4j.model.output.Response;
import dev.langchain4j.service.TokenStream;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;
import java.util.function.Consumer;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(AssistantController.class)
class AssistantControllerTests {

	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private Assistant assistant;

	@Test
	void preservesLineBreaksInStreamedMessages() throws Exception {
		stubAssistantResponse("first line\nsecond line");

		var result = this.mockMvc
			.perform(post("/chat/{user}", UUID.randomUUID()).contentType("application/json").content("\"question\""))
			.andExpect(request().asyncStarted())
			.andReturn();

		this.mockMvc.perform(asyncDispatch(result))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("first line\\nsecond line")));
	}

	@Test
	void repliesWithErrorMessageWhenAssistantThrows() throws Exception {
		given(this.assistant.chat(any(UUID.class), any())).willThrow(new IllegalStateException("LLM unreachable"));

		var result = this.mockMvc
			.perform(post("/chat/{user}", UUID.randomUUID()).contentType("application/json").content("\"question\""))
			.andExpect(request().asyncStarted())
			.andReturn();

		this.mockMvc.perform(asyncDispatch(result))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString(AssistantController.CHAT_ERROR_MESSAGE)))
			.andExpect(content().string(not(containsString("LLM unreachable"))));
	}

	private void stubAssistantResponse(String response) {
		TokenStream tokenStream = mock(TokenStream.class);
		given(this.assistant.chat(any(UUID.class), any())).willReturn(tokenStream);
		given(tokenStream.onPartialResponse(any())).willAnswer(invocation -> {
			Consumer<String> callback = invocation.getArgument(0);
			callback.accept(response);
			return tokenStream;
		});
		given(tokenStream.onCompleteResponse(any())).willAnswer(invocation -> {
			Consumer<Object> callback = invocation.getArgument(0);
			callback.accept(null);
			return tokenStream;
		});
		given(tokenStream.onError(any())).willReturn(tokenStream);
	}

	@Nested
	class WithModerationModelTests {

		@MockitoBean
		private ModerationModel moderationModel;

		@Test
		void blocksFlaggedMessageWithoutCallingAssistant() throws Exception {
			String harmfulQuery = "\"I will punch the veterinarian\"";
			given(this.moderationModel.moderate(harmfulQuery))
				.willReturn(Response.from(Moderation.flagged(harmfulQuery)));

			var result = mockMvc
				.perform(post("/chat/{user}", UUID.randomUUID()).contentType("application/json").content(harmfulQuery))
				.andExpect(request().asyncStarted())
				.andReturn();

			mockMvc.perform(asyncDispatch(result))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString(AssistantController.MODERATION_BLOCKED_MESSAGE)));
			verifyNoInteractions(assistant);
		}

		@Test
		void delegatesToAssistantWhenMessageIsNotFlagged() throws Exception {
			String safeQuery = "\"Please list the owners\"";
			given(this.moderationModel.moderate(safeQuery)).willReturn(Response.from(Moderation.notFlagged()));
			stubAssistantResponse("Here are the owners");

			var result = mockMvc
				.perform(post("/chat/{user}", UUID.randomUUID()).contentType("application/json").content(safeQuery))
				.andExpect(request().asyncStarted())
				.andReturn();

			mockMvc.perform(asyncDispatch(result))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("Here are the owners")));
			verify(this.moderationModel).moderate(safeQuery);
			verify(assistant).chat(any(UUID.class), anyString());
		}

		@Test
		void delegatesToAssistantWhenModerationFails() throws Exception {
			String query = "\"Please list the owners\"";
			given(this.moderationModel.moderate(query)).willThrow(new IllegalStateException());
			stubAssistantResponse("Here are the owners");

			var result = mockMvc
				.perform(post("/chat/{user}", UUID.randomUUID()).contentType("application/json").content(query))
				.andExpect(request().asyncStarted())
				.andReturn();

			mockMvc.perform(asyncDispatch(result))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("Here are the owners")));
			verify(this.moderationModel).moderate(query);
			verify(assistant).chat(any(UUID.class), anyString());
		}

	}

}
