package org.openmrs.module.fua.web.controller;

import java.lang.reflect.Method;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import org.junit.Test;
import org.openmrs.Encounter;
import org.openmrs.EncounterType;
import org.openmrs.Visit;

import static org.junit.Assert.*;

public class VisitEncounterTypeTest {

	@Test
	public void distinguishesTriageWithoutExposingOtherTypeMetadataOrVoidedEncounters() throws Exception {
		Visit visit = new Visit();
		visit.setEncounters(new LinkedHashSet<>());
		EncounterType type = new EncounterType();
		type.setUuid("67a71486-1a54-468f-ac3e-7091a9a79584");
		type.setName("Triaje");
		type.setDescription("internal-data");
		Encounter first = new Encounter();
		first.setEncounterType(type);
		visit.addEncounter(first);
		visit.addEncounter(new Encounter());
		Encounter voided = new Encounter();
		voided.setVoided(true);
		voided.setEncounterType(type);
		visit.addEncounter(voided);

		Method build = FuaController.class.getDeclaredMethod("buildVisitPayload", Visit.class);
		build.setAccessible(true);
		Map<?, ?> payload = (Map<?, ?>) build.invoke(new FuaController(), visit);
		List<?> values = (List<?>) payload.get("encounters");
		assertEquals(2, values.size());
		Map<?, ?> triage = (Map<?, ?>) ((Map<?, ?>) values.get(0)).get("encounterType");
		assertEquals(type.getUuid(), triage.get("uuid"));
		assertEquals("Triaje", triage.get("display"));
		assertFalse("The old generator cannot render string weights by name", triage.containsKey("name"));
		assertEquals(2, triage.size());
		assertFalse(values.toString().contains("internal-data"));
		assertFalse(((Map<?, ?>) values.get(1)).containsKey("encounterType"));
	}
}
