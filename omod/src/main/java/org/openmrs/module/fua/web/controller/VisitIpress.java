package org.openmrs.module.fua.web.controller;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.openmrs.Location;
import org.openmrs.LocationAttribute;

/** The visit may belong to a care unit inside a facility. Never assume a default facility. */
final class VisitIpress {

	// Código Único IPRESS in sihsalus-content, configuration/attributetypes/attribute_types.csv.
	static final String CODE = "5fd2b028-5b40-4c85-9a65-01a7ea2cde2b";
	private static final Pattern EIGHT_DIGITS = Pattern.compile("[0-9]{8}");

	private VisitIpress() {
	}

	static Map<String, String> from(Location location) {
		Set<Location> seen = new HashSet<>();
		for (Location site = location; site != null && seen.add(site); site = site.getParentLocation()) {
			if (Boolean.TRUE.equals(site.getRetired())) return null;
			String code = null;
			if (site.getAttributes() == null) continue;
			for (LocationAttribute attribute : site.getAttributes()) {
				if (attribute == null || Boolean.TRUE.equals(attribute.getVoided()) || attribute.getAttributeType() == null
				        || !CODE.equals(attribute.getAttributeType().getUuid())) continue;
				// A conflicting local code must not be replaced by the parent's code.
				if (code != null || Boolean.TRUE.equals(attribute.getAttributeType().getRetired())) return null;
				String raw = attribute.getValueReference();
				if (raw == null || !EIGHT_DIGITS.matcher(raw.trim()).matches() || "00000000".equals(raw.trim())) return null;
				code = raw.trim();
			}
			if (code == null) continue;
			String name = site.getName();
			if (name == null || name.trim().isEmpty()) return null;
			Map<String, String> ipress = new LinkedHashMap<>();
			ipress.put("code", code);
			ipress.put("name", name.trim());
			return ipress;
		}
		return null;
	}
}
