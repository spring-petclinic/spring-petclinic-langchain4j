package org.springframework.samples.petclinic.chat;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.samples.petclinic.owner.Owner;
import org.springframework.samples.petclinic.owner.OwnerRepository;
import org.springframework.samples.petclinic.owner.Pet;
import org.springframework.samples.petclinic.owner.PetType;
import org.springframework.samples.petclinic.owner.Visit;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = "spring.autoconfigure.exclude=dev.langchain4j.openai.spring.OpenAiAutoConfiguration")
@ActiveProfiles("test")
@Import(AssistantVisitToolTests.TestModelsConfiguration.class)
class AssistantVisitToolTests {

	@Autowired
	private AssistantTool assistantTool;

	@Autowired
	private Assistant assistant;

	@Autowired
	private OwnerRepository ownerRepository;

	@Autowired
	private RecordingStreamingChatModel streamingChatModel;

	@Test
	@DirtiesContext
	void addsTodaysVisitToNewlyAddedPetThroughAssistant() throws Exception {
		// Step 1: add Moopsie (dog) to Betty Davis (ownerId = 2)
		PetType dog = this.assistantTool.populatePetTypes()
			.stream()
			.filter(type -> "dog".equalsIgnoreCase(type.getName()))
			.findFirst()
			.orElseThrow();
		Pet moopsie = new Pet();
		moopsie.setType(dog);
		moopsie.setBirthDate(LocalDate.of(2024, 10, 2));
		Owner betty = this.assistantTool.addPetToOwner(moopsie, "Moopsie", 2);
		Pet savedMoopsie = betty.getPet("Moopsie");
		assertThat(savedMoopsie).isNotNull();
		assertThat(savedMoopsie.getId()).isNotNull();

		// Step 2: invoke addVisitToPet via LangChain4j Assistant without a description
		LocalDate today = LocalDate.now();
		this.streamingChatModel.configure(betty.getId(), savedMoopsie.getId(), today);
		CompletableFuture<ChatResponse> completed = new CompletableFuture<>();

		this.assistant.chat(UUID.randomUUID(), "Add today's visit to Moopsie.")
			.onCompleteResponse(completed::complete)
			.onError(completed::completeExceptionally)
			.start();

		ChatResponse finalResponse = completed.get(10, TimeUnit.SECONDS);
		assertThat(finalResponse.aiMessage().text()).contains("Moopsie");

		List<ChatRequest> requests = this.streamingChatModel.requests();
		assertThat(requests).hasSize(2);
		assertThat(requests.get(0).toolSpecifications()).extracting("name").contains("addVisitToPet");

		List<ToolExecutionResultMessage> toolResults = requests.get(1)
			.messages()
			.stream()
			.filter(ToolExecutionResultMessage.class::isInstance)
			.map(ToolExecutionResultMessage.class::cast)
			.toList();
		assertThat(toolResults).hasSize(1);
		assertThat(toolResults.get(0).toolName()).isEqualTo("addVisitToPet");
		assertThat(toolResults.get(0).isError()).isNotEqualTo(Boolean.TRUE);

		Owner reloadedBetty = this.ownerRepository.findById(betty.getId()).orElseThrow();
		Pet reloadedMoopsie = reloadedBetty.getPet(savedMoopsie.getId());
		assertThat(reloadedMoopsie).isNotNull();
		assertThat(reloadedMoopsie.getVisits()).hasSize(1);
		Visit visit = reloadedMoopsie.getVisits().iterator().next();
		assertThat(visit.getDate()).isEqualTo(today);
		assertThat(visit.getDescription()).isEqualTo("General checkup");
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class TestModelsConfiguration {

		@Bean
		ChatModel testChatModel() {
			return new ChatModel() {
				@Override
				public ChatResponse doChat(ChatRequest chatRequest) {
					return ChatResponse.builder().aiMessage(AiMessage.from("no")).build();
				}
			};
		}

		@Bean
		RecordingStreamingChatModel testStreamingChatModel() {
			return new RecordingStreamingChatModel();
		}

	}

	static class RecordingStreamingChatModel implements StreamingChatModel {

		private final List<ChatRequest> capturedRequests = new CopyOnWriteArrayList<>();

		private final AtomicInteger round = new AtomicInteger();

		private Integer ownerId;

		private Integer petId;

		private LocalDate visitDate;

		void configure(Integer ownerId, Integer petId, LocalDate visitDate) {
			this.capturedRequests.clear();
			this.round.set(0);
			this.ownerId = ownerId;
			this.petId = petId;
			this.visitDate = visitDate;
		}

		List<ChatRequest> requests() {
			return this.capturedRequests;
		}

		@Override
		public void doChat(ChatRequest chatRequest, StreamingChatResponseHandler handler) {
			this.capturedRequests.add(chatRequest);
			if (this.round.getAndIncrement() == 0) {
				String arguments = "{\"ownerId\":%d,\"petId\":%d,\"date\":\"%s\"}".formatted(this.ownerId, this.petId,
						this.visitDate);
				ToolExecutionRequest call = ToolExecutionRequest.builder()
					.id("call-add-visit")
					.name("addVisitToPet")
					.arguments(arguments)
					.build();
				handler.onCompleteResponse(ChatResponse.builder().aiMessage(AiMessage.from(call)).build());
			}
			else {
				String answer = "Today's visit has been added for Moopsie.";
				handler.onPartialResponse(answer);
				handler.onCompleteResponse(ChatResponse.builder().aiMessage(AiMessage.from(answer)).build());
			}
		}

	}

}
