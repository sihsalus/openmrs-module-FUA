package org.openmrs.module.fua.web.controller;

import java.lang.reflect.Method;
import java.util.LinkedHashSet;
import java.util.Map;

import org.junit.Test;
import org.openmrs.Visit;
import org.openmrs.VisitAttribute;
import org.openmrs.VisitAttributeType;

import static org.junit.Assert.*;
import static org.openmrs.module.fua.web.controller.VisitSisCoverage.*;

public class VisitSisCoverageTest {
	private static final String VERIFIED = "2026-12-02T08:30:00.000-05:00";
	private static final String CODE = "170-2-00000123";

	private void add(Visit visit, String key, String value, boolean voided) {
		VisitAttributeType type = new VisitAttributeType();
		type.setUuid(key);
		VisitAttribute attribute = new VisitAttribute();
		attribute.setAttributeType(type);
		attribute.setValueReferenceInternal(value);
		attribute.setVoided(voided);
		attribute.setOwner(visit);
		visit.getAttributes().add(attribute);
	}

	private Visit visit(String payer, String number, String status, String time) {
		Visit visit = new Visit();
		visit.setAttributes(new LinkedHashSet<>());
		if (payer != null) add(visit, PAYER, payer, false);
		if (number != null) add(visit, NUMBER, number, false);
		if (status != null) add(visit, STATUS, status, false);
		if (time != null) add(visit, CHECKED_AT, time, false);
		return visit;
	}

	@Test
	public void controllerOnlyAddsTheVerifiedNumberToTheVisitPayload() throws Exception {
		Method build = FuaController.class.getDeclaredMethod("buildVisitPayload", Visit.class);
		build.setAccessible(true);
		FuaController controller = new FuaController();
		Visit record = visit(SIS, CODE, ACTIVE, VERIFIED);
		add(record, "unrelated", "other-attribute", false);
		Map<?, ?> payload = (Map<?, ?>) build.invoke(controller, record);
		assertEquals(CODE, payload.get("sisInsuranceNumber"));
		assertFalse(payload.containsKey("attributes"));
		assertFalse(payload.toString().contains("other-attribute"));
		Map<?, ?> incomplete = (Map<?, ?>) build.invoke(controller, visit(SIS, CODE, ACTIVE, null));
		assertNull(incomplete.get("sisInsuranceNumber"));
	}

	@Test
	public void passesOnlyTheNumberRecordedOnThisVisit() {
		assertEquals(CODE, activeNumber(visit(SIS, " " + CODE + " ", ACTIVE, VERIFIED)));
		assertEquals("E-00000345", activeNumber(visit(SIS, "E-00000345", ACTIVE, "2026-12-01T13:00:00Z")));
	}

	@Test
	public void ignoresVoidedNumbersAndUnrelatedAttributes() {
		Visit visit = visit(SIS, CODE, ACTIVE, VERIFIED);
		add(visit, NUMBER, "E-00000678", true);
		add(visit, "other", "value", false);
		assertEquals(CODE, activeNumber(visit));
	}

	@Test
	public void refusesIncompleteOrNonSisCoverage() {
		assertNull(activeNumber(new Visit()));
		assertNull(activeNumber(visit(null, CODE, ACTIVE, VERIFIED)));
		assertNull(activeNumber(visit("other", CODE, ACTIVE, VERIFIED)));
		assertNull(activeNumber(visit(SIS, null, ACTIVE, VERIFIED)));
		assertNull(activeNumber(visit(SIS, " ", ACTIVE, VERIFIED)));
		assertNull(activeNumber(visit(SIS, CODE, null, VERIFIED)));
		assertNull(activeNumber(visit(SIS, CODE, "inactive", VERIFIED)));
		assertNull(activeNumber(visit(SIS, CODE, ACTIVE, null)));
	}

	@Test
	public void neverPicksTheFirstOfTwoCurrentNumbers() {
		Visit visit = visit(SIS, CODE, ACTIVE, VERIFIED);
		add(visit, NUMBER, "E-00000678", false);
		assertNull(activeNumber(visit));
	}

	@Test
	public void requiresARealVerificationDateTimeAndOffset() {
		for (String time : new String[] { "2026-12-02", "2026-02-30T14:00:00Z", "2026-12-02T08:30:00",
				"2026-12-02T08:30Z", "2026-12-02T25:00:00Z", "2026-12-02T00:00:00+88:30" }) {
			assertNull(time, activeNumber(visit(SIS, CODE, ACTIVE, time)));
		}
	}
}
