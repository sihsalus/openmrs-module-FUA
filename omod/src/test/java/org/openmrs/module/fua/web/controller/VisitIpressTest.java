package org.openmrs.module.fua.web.controller;

import java.lang.reflect.Method;
import java.util.LinkedHashSet;
import java.util.Map;

import org.junit.Test;
import org.openmrs.Location;
import org.openmrs.LocationAttribute;
import org.openmrs.LocationAttributeType;
import org.openmrs.Visit;

import static org.junit.Assert.*;

public class VisitIpressTest {

	private Location site(String name, Location parent) {
		Location site = new Location();
		site.setName(name);
		site.setParentLocation(parent);
		site.setAttributes(new LinkedHashSet<>());
		return site;
	}

	private LocationAttribute add(Location site, String key, String value) {
		LocationAttributeType type = new LocationAttributeType();
		type.setUuid(key);
		LocationAttribute attr = new LocationAttribute();
		attr.setAttributeType(type);
		attr.setOwner(site);
		attr.setValueReferenceInternal(value);
		site.getAttributes().add(attr);
		return attr;
	}

	@Test
	public void sendsOnlyTheClosestFacilityAndPreservesTheVisitLocation() throws Exception {
		Location parent = site(" Hospital QA ", null);
		add(parent, VisitIpress.CODE, " 00000213 ");
		add(parent, "other", "private-note");
		Location child = site("UPSS de prueba", parent);
		Visit visit = new Visit();
		visit.setLocation(child);
		Method build = FuaController.class.getDeclaredMethod("buildVisitPayload", Visit.class);
		build.setAccessible(true);
		Map<?, ?> payload = (Map<?, ?>) build.invoke(new FuaController(), visit);
		Map<?, ?> location = (Map<?, ?>) payload.get("location");
		assertEquals(child.getUuid(), location.get("uuid"));
		assertEquals("UPSS de prueba", location.get("name"));
		Map<?, ?> ipress = (Map<?, ?>) location.get("ipress");
		assertEquals(2, ipress.size());
		assertEquals("Hospital QA", ipress.get("name"));
		assertEquals("00000213", ipress.get("code"));
		assertFalse(payload.toString().contains("private-note"));
	}

	@Test
	public void prefersTheChildsOwnCodeAndIgnoresVoidedValues() {
		Location parent = site("Hospital QA", null);
		add(parent, VisitIpress.CODE, "00000111");
		Location child = site("Centro QA", parent);
		add(child, VisitIpress.CODE, "00000999").setVoided(true);
		add(child, VisitIpress.CODE, "00000222");
		assertEquals("00000222", VisitIpress.from(child).get("code"));
		assertEquals("Centro QA", VisitIpress.from(child).get("name"));
	}

	@Test
	public void doesNotReplaceBadOrConflictingCodesWithTheParent() {
		Location parent = site("Hospital QA", null);
		add(parent, VisitIpress.CODE, "00000111");
		for (String code : new String[] { "00000000", "1234", "123456789", "0000000A", " ", "0000 111" }) {
			Location child = site("Centro QA", parent);
			add(child, VisitIpress.CODE, code);
			assertNull(VisitIpress.from(child));
		}
		Location child = site("Centro QA", parent);
		add(child, VisitIpress.CODE, "00000222");
		add(child, VisitIpress.CODE, "00000333");
		assertNull(VisitIpress.from(child));
	}

	@Test
	public void refusesRetiredFacilitiesAttributesAndMissingNames() {
		Location parent = site("Old QA", null);
		add(parent, VisitIpress.CODE, "00000111");
		parent.setRetired(true);
		assertNull(VisitIpress.from(site("UPSS", parent)));
		Location current = site("New QA", null);
		add(current, VisitIpress.CODE, "00000222").getAttributeType().setRetired(true);
		assertNull(VisitIpress.from(current));
		Location missing = site(" ", null);
		add(missing, VisitIpress.CODE, "00000333");
		assertNull(VisitIpress.from(missing));
	}

	@Test(timeout = 2000)
	public void stopsWhenNoFacilityCanBeIdentified() {
		assertNull(VisitIpress.from(null));
		Location parent = site("A", null);
		assertNull(VisitIpress.from(parent));
		Location child = site("B", parent);
		parent.setParentLocation(child);
		assertNull(VisitIpress.from(child));
	}
}
