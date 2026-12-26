package org.springframework.samples.petclinic.owner;

import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Search criteria for {@link Owner}s. Matching is case-insensitive. A {@code null} or
 * blank criterion is ignored.
 *
 * @author Antoine Rey
 */
public final class OwnerSpecifications {

	private static final char ESCAPE = '!';

	private OwnerSpecifications() {
	}

	/**
	 * Each word of the given name must be contained in the first name or the last name,
	 * so that "Betty", "Betty Davis" and "Davis Betty" all match Betty Davis.
	 */
	public static Specification<Owner> hasName(String name) {
		if (!StringUtils.hasText(name)) {
			return Specification.unrestricted();
		}
		return (owner, query, cb) -> {
			List<Predicate> words = new ArrayList<>();
			for (String word : normalize(name).split("\\s+")) {
				String pattern = "%" + escapeLike(word) + "%";
				words.add(cb.or(cb.like(cb.lower(owner.get("firstName")), pattern, ESCAPE),
						cb.like(cb.lower(owner.get("lastName")), pattern, ESCAPE)));
			}
			return cb.and(words.toArray(Predicate[]::new));
		};
	}

	public static Specification<Owner> livesIn(String city) {
		if (!StringUtils.hasText(city)) {
			return Specification.unrestricted();
		}
		return (owner, query, cb) -> cb.equal(cb.lower(owner.get("city")), normalize(city));
	}

	/**
	 * When both the pet name and the pet type are given, they must match the same pet.
	 */
	public static Specification<Owner> hasPet(String petName, String petType) {
		if (!StringUtils.hasText(petName) && !StringUtils.hasText(petType)) {
			return Specification.unrestricted();
		}
		return (owner, query, cb) -> {
			// A subquery rather than a join: no duplicated owners, so pagination is right
			Subquery<Integer> subquery = query.subquery(Integer.class);
			Root<Owner> correlatedOwner = subquery.correlate(owner);
			Join<Owner, Pet> pet = correlatedOwner.join("pets");
			List<Predicate> predicates = new ArrayList<>();
			if (StringUtils.hasText(petName)) {
				predicates.add(cb.equal(cb.lower(pet.get("name")), normalize(petName)));
			}
			if (StringUtils.hasText(petType)) {
				predicates.add(cb.equal(cb.lower(pet.get("type").get("name")), normalize(petType)));
			}
			subquery.select(pet.get("id")).where(predicates.toArray(Predicate[]::new));
			return cb.exists(subquery);
		};
	}

	private static String normalize(String value) {
		return value.strip().toLowerCase(Locale.ROOT);
	}

	private static String escapeLike(String value) {
		return value.replace("!", "!!").replace("%", "!%").replace("_", "!_");
	}

}
