package org.springframework.samples.petclinic.chat;

import org.springframework.samples.petclinic.owner.Owner;

import java.util.List;

/**
 * A page of owners returned to the LLM. The totals let it know whether the list is
 * complete.
 *
 * @param owners the owners of the requested page
 * @param totalOwners the number of owners matching the criteria, across all pages
 * @param page the page number, starting at 1
 * @param totalPages the number of pages
 */
public record OwnerSearchResult(List<Owner> owners, long totalOwners, int page, int totalPages) {
}
