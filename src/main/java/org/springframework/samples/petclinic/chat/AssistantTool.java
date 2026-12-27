package org.springframework.samples.petclinic.chat;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.samples.petclinic.owner.*;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.util.List;

/**
 * Functions that are invoked by the LLM will use this bean to query the system of record
 * for information such as listing owners and vets, or adding pets to an owner.
 *
 * @author Oded Shopen
 * @author Antoine Rey
 */
@Component
public class AssistantTool {

	private static final int OWNERS_PAGE_SIZE = 20;

	private final OwnerRepository ownerRepository;

	private final PetTypeRepository petTypeRepository;

	public AssistantTool(OwnerRepository ownerRepository, PetTypeRepository petTypeRepository) {
		this.ownerRepository = ownerRepository;
		this.petTypeRepository = petTypeRepository;
	}

	/**
	 * This tool is available to {@link Assistant}
	 */
	@Tool("current date, today")
	String currentDate() {
		return LocalDate.now().toString();
	}

	@Tool("""
			Search the owners of the pet clinic: ownerId, name, address, phone number, pets and visits. \
			All criteria are optional and combined with AND. Without any criteria, all owners are listed. \
			Results are paginated: if totalPages is greater than 1, give the user the total number of owners""")
	public OwnerSearchResult findOwners(
			@P(value = "First name, last name or full name of the owner, or a part of it",
					required = false) String ownerName,
			@P(value = "City where the owner lives", required = false) String city,
			@P(value = "Name of one of the owner's pets", required = false) String petName,
			@P(value = "Type of pet in English and singular, e.g. dog", required = false) String petType,
			@P(value = "Page number, starting at 1. Default is 1", required = false) Integer page) {
		checkPetType(petType);
		int pageNumber = (page == null) ? 1 : Math.max(page, 1);
		// "Contains" search on the name: no index is used. For large volumes, consider a
		// database-specific one, such as pg_trgm on PostgreSQL.
		Specification<Owner> criteria = OwnerSpecifications.hasName(ownerName)
			.and(OwnerSpecifications.livesIn(city))
			.and(OwnerSpecifications.hasPet(petName, petType));
		Pageable pageable = PageRequest.of(pageNumber - 1, OWNERS_PAGE_SIZE, Sort.by("lastName", "firstName", "id"));
		Page<Owner> owners = ownerRepository.findAll(criteria, pageable);
		return new OwnerSearchResult(owners.getContent(), owners.getTotalElements(), pageNumber,
				owners.getTotalPages());
	}

	/**
	 * Rather than an empty result that would mislead the LLM, the error message gives it
	 * the valid pet types.
	 */
	private void checkPetType(String petType) {
		if (!StringUtils.hasText(petType)) {
			return;
		}
		List<String> validTypes = petTypeRepository.findPetTypes().stream().map(PetType::getName).toList();
		if (validTypes.stream().noneMatch(petType.strip()::equalsIgnoreCase)) {
			throw new IllegalArgumentException(
					"Unknown pet type '%s'. Valid pet types: %s".formatted(petType, String.join(", ", validTypes)));
		}
	}

	@Tool("Add a pet with the specified petTypeId, to an owner identified by the ownerId")
	public Owner addPetToOwner(Pet pet, String petName, Integer ownerId) {
		Owner owner = ownerRepository.findById(ownerId).orElseThrow();
		// Waiting for https://github.com/langchain4j/langchain4j/issues/2249
		pet.setName(petName);
		owner.addPet(pet);
		return this.ownerRepository.save(owner);
	}

	@Tool("""
			Add a visit to a pet identified by its ownerId and petId. \
			The visit date must be in YYYY-MM-DD format (use currentDate for today). \
			If the user does not specify a visit description, use 'General checkup'.""")
	public Owner addVisitToPet(@P("The owner's ID") Integer ownerId, @P("The pet's ID") Integer petId,
			@P(value = "The visit date in YYYY-MM-DD format; defaults to today if not specified",
					required = false) String date,
			@P(value = "Description of the visit; defaults to 'General checkup' if not specified",
					required = false) String description) {
		Owner owner = this.ownerRepository.findById(ownerId)
			.orElseThrow(() -> new IllegalArgumentException("Owner not found with id: " + ownerId));
		Visit visit = new Visit();
		visit.setDate(date != null && !date.isBlank() ? LocalDate.parse(date) : LocalDate.now());
		visit.setDescription(description != null && !description.isBlank() ? description : "General checkup");
		owner.addVisit(petId, visit);
		return this.ownerRepository.save(owner);
	}

	@Tool("List all pairs of petTypeId and pet type name")
	public List<PetType> populatePetTypes() {
		return this.petTypeRepository.findPetTypes();
	}

	@Tool("""
			Add a new pet owner to the pet clinic. \
			The Owner must include a first name and a last name as two separate words, \
			plus an address and a 10-digit phone number""")
	public Owner addOwnerToPetclinic(Owner owner) {
		return ownerRepository.save(owner);
	}

}
