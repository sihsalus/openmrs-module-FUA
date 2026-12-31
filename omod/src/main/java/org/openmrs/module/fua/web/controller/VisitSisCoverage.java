package org.openmrs.module.fua.web.controller;

import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

import org.openmrs.Visit;
import org.openmrs.VisitAttribute;

/** Snapshot of this visit. A person's current affiliation can differ from a previous visit. */
final class VisitSisCoverage {

	// References to the visit metadata provisioned by sihsalus-content. Coded values are stored as UUIDs.
	static final String PAYER = "3a988e33-a6c0-4b76-b924-01abb998944b";

	static final String NUMBER = "aac48226-d143-4274-80e0-264db4e368ee";

	static final String STATUS = "5e13e902-2030-4f65-b9d5-9a4810c9a603";

	static final String CHECKED_AT = "e3a66f60-4abe-4948-b323-7c4935d8eb8a";

	static final String SIS = "97c6e901-7570-4ab8-a9c0-9cf2b0f5bc0c";

	static final String ACTIVE = "9b3df0a1-0c58-4f55-9868-9c38f1db2051";

	// Same timestamp contract as the shared visit insurance resource, including an explicit offset.
	private static final Pattern TIMESTAMP = Pattern
	        .compile("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:[.][0-9]{1,3})?(?:Z|[+-][0-9]{2}:[0-9]{2})");

	private VisitSisCoverage() {
	}

	static String activeNumber(Visit visit) {
		Map<String, String> values = new HashMap<>();
		for (VisitAttribute attribute : visit.getActiveAttributes()) {
			if (attribute.getAttributeType() == null) continue;
			String key = attribute.getAttributeType().getUuid();
			if (!PAYER.equals(key) && !NUMBER.equals(key) && !STATUS.equals(key) && !CHECKED_AT.equals(key)) continue;
			String value = attribute.getValueReference();
			if (value == null || value.trim().isEmpty() || values.containsKey(key)) return null;
			values.put(key, value.trim());
		}
		if (!SIS.equals(values.get(PAYER)) || !ACTIVE.equals(values.get(STATUS))) return null;
		String checked = values.get(CHECKED_AT);
		if (checked == null || !TIMESTAMP.matcher(checked).matches()) return null;
		try {
			OffsetDateTime.parse(checked);
		} catch (DateTimeParseException invalid) {
			return null;
		}
		// An incomplete record must not be completed from a DNI or from the person's insurance.
		return values.get(NUMBER);
	}
}
