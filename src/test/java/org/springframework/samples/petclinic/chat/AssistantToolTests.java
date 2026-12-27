package org.springframework.samples.petclinic.chat;

import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.agent.tool.ToolSpecifications;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase.Replace;
import org.springframework.samples.petclinic.owner.Owner;
import org.springframework.samples.petclinic.owner.OwnerRepository;
import org.springframework.samples.petclinic.owner.Pet;
import org.springframework.samples.petclinic.owner.PetTypeRepository;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

@DataJpaTest
@AutoConfigureTestDatabase(replace = Replace.NONE)
class AssistantToolTests {

	@Autowired
	private OwnerRepository owners;

	@Autowired
	private PetTypeRepository types;

	private AssistantTool assistantTool;

	@BeforeEach
	void setUp() {
		this.assistantTool = new AssistantTool(this.owners, this.types);
	}

	@Test
	void listsAllOwnersWithoutCriteria() {
		OwnerSearchResult result = this.assistantTool.findOwners(null, null, null, null, null);

		assertThat(result.owners()).hasSize(10);
		assertThat(result.owners()).extracting(Owner::getLastName).startsWith("Black", "Coleman", "Davis");
		assertThat(result.totalOwners()).isEqualTo(10);
		assertThat(result.page()).isEqualTo(1);
		assertThat(result.totalPages()).isEqualTo(1);
	}

	@Test
	void ignoresBlankCriteria() {
		assertThat(this.assistantTool.findOwners("", " ", "", " ", 0).totalOwners()).isEqualTo(10);
	}

	@ParameterizedTest
	@ValueSource(strings = { "Betty", "betty davis", "Davis Betty", " ett  avi " })
	void findsOwnerByAnyPartOfTheName(String ownerName) {
		assertThat(fullNames(this.assistantTool.findOwners(ownerName, null, null, null, null)))
			.containsExactly("Betty Davis");
	}

	@ParameterizedTest
	@ValueSource(strings = { "%", "_", "!", "Betty Franklin" })
	void findsNoOwnerWhenTheNameDoesNotMatch(String ownerName) {
		OwnerSearchResult result = this.assistantTool.findOwners(ownerName, null, null, null, null);

		assertThat(result.owners()).isEmpty();
		assertThat(result.totalOwners()).isZero();
	}

	@Test
	void findsOwnersByCity() {
		assertThat(fullNames(this.assistantTool.findOwners(null, "madison", null, null, null)))
			.containsExactly("Maria Escobito", "George Franklin", "Peter McTavish", "David Schroeder");
	}

	@Test
	void findsOwnersByPetTypeWithoutDuplicates() {
		// Eduardo Rodriquez has two dogs
		OwnerSearchResult result = this.assistantTool.findOwners(null, null, null, "Dog", null);

		assertThat(fullNames(result)).containsExactly("Maria Escobito", "Carlos Estaban", "Eduardo Rodriquez");
		assertThat(result.totalOwners()).isEqualTo(3);
	}

	@Test
	void petNameAndPetTypeMatchTheSamePet() {
		assertThat(fullNames(this.assistantTool.findOwners(null, null, "lucky", null, null)))
			.containsExactly("Jeff Black", "Carlos Estaban");
		assertThat(fullNames(this.assistantTool.findOwners(null, null, "lucky", "dog", null)))
			.containsExactly("Carlos Estaban");
		// Carlos Estaban has a cat, but its name is Sly
		assertThat(this.assistantTool.findOwners(null, null, "lucky", "cat", null).owners()).isEmpty();
	}

	@Test
	void returnsAllThePetsOfAMatchingOwner() {
		OwnerSearchResult result = this.assistantTool.findOwners(null, null, "Sly", null, null);

		assertThat(result.owners()).singleElement()
			.satisfies(owner -> assertThat(owner.getPets()).extracting("name").containsExactly("Lucky", "Sly"));
	}

	@Test
	void combinesCriteria() {
		assertThat(fullNames(this.assistantTool.findOwners(null, "Madison", null, "dog", null)))
			.containsExactly("Maria Escobito");
	}

	@Test
	void unknownPetTypeGivesTheValidOnes() {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> this.assistantTool.findOwners(null, null, null, "chien", null))
			.withMessage("Unknown pet type 'chien'. Valid pet types: bird, cat, dog, hamster, lizard, snake");
	}

	@Test
	void paginatesOwners() {
		for (int i = 0; i < 15; i++) {
			Owner owner = new Owner();
			owner.setFirstName("Zoe");
			owner.setLastName("Zimmer");
			owner.setAddress("1 Main St.");
			owner.setCity("Madison");
			owner.setTelephone("6085550000");
			this.owners.save(owner);
		}

		OwnerSearchResult firstPage = this.assistantTool.findOwners(null, null, null, null, 1);
		OwnerSearchResult secondPage = this.assistantTool.findOwners(null, null, null, null, 2);
		OwnerSearchResult afterLastPage = this.assistantTool.findOwners(null, null, null, null, 3);

		assertThat(firstPage.owners()).hasSize(20);
		assertThat(firstPage.totalOwners()).isEqualTo(25);
		assertThat(firstPage.totalPages()).isEqualTo(2);
		assertThat(secondPage.owners()).hasSize(5).doesNotContainAnyElementsOf(firstPage.owners());
		assertThat(afterLastPage.owners()).isEmpty();
		assertThat(afterLastPage.totalOwners()).isEqualTo(25);
	}

	@Test
	void allCriteriaAreOptionalForTheLlm() {
		ToolSpecification findOwners = ToolSpecifications.toolSpecificationsFrom(AssistantTool.class)
			.stream()
			.filter(tool -> tool.name().equals("findOwners"))
			.findFirst()
			.orElseThrow();

		assertThat(findOwners.parameters().properties()).containsOnlyKeys("ownerName", "city", "petName", "petType",
				"page");
		assertThat(findOwners.parameters().required()).isEmpty();
	}

	@Test
	void addVisitToPetPersistsVisitWithExplicitDateAndDescription() {
		LocalDate visitDate = LocalDate.now();
		Owner updatedOwner = this.assistantTool.addVisitToPet(2, 2, visitDate.toString(), "Annual vaccination");

		Pet basil = updatedOwner.getPet(2);
		assertThat(basil).isNotNull();
		assertThat(basil.getVisits()).anySatisfy(visit -> {
			assertThat(visit.getId()).isNotNull();
			assertThat(visit.getDate()).isEqualTo(visitDate);
			assertThat(visit.getDescription()).isEqualTo("Annual vaccination");
		});
	}

	@Test
	void addVisitToPetDefaultsDateAndDescriptionWhenMissing() {
		LocalDate today = LocalDate.now();
		Owner updatedOwner = this.assistantTool.addVisitToPet(2, 2, null, "   ");

		Pet basil = updatedOwner.getPet(2);
		assertThat(basil).isNotNull();
		assertThat(basil.getVisits()).anySatisfy(visit -> {
			assertThat(visit.getId()).isNotNull();
			assertThat(visit.getDate()).isEqualTo(today);
			assertThat(visit.getDescription()).isEqualTo("General checkup");
		});
	}

	@Test
	void addVisitToPetThrowsWhenOwnerNotFound() {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> this.assistantTool.addVisitToPet(9999, 2, LocalDate.now().toString(), "Checkup"))
			.withMessageContaining("Owner not found");
	}

	@Test
	void addVisitToPetThrowsWhenPetNotFound() {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> this.assistantTool.addVisitToPet(2, 9999, LocalDate.now().toString(), "Checkup"))
			.withMessageContaining("Invalid Pet identifier");
	}

	@Test
	void addVisitToPetRequiresOnlyOwnerAndPetIdsForTheLlm() {
		ToolSpecification addVisitToPet = ToolSpecifications.toolSpecificationsFrom(AssistantTool.class)
			.stream()
			.filter(tool -> tool.name().equals("addVisitToPet"))
			.findFirst()
			.orElseThrow();

		assertThat(addVisitToPet.parameters().properties()).containsOnlyKeys("ownerId", "petId", "date", "description");
		assertThat(addVisitToPet.parameters().required()).containsExactlyInAnyOrder("ownerId", "petId");
	}

	private static List<String> fullNames(OwnerSearchResult result) {
		return result.owners().stream().map(owner -> owner.getFirstName() + " " + owner.getLastName()).toList();
	}

}
