package org.openmrs.module.fua.web.controller;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.junit.Before;
import org.junit.Test;
import org.openmrs.CodedOrFreeText;
import org.openmrs.Concept;
import org.openmrs.ConceptName;
import org.openmrs.ConditionVerificationStatus;
import org.openmrs.Diagnosis;
import org.openmrs.Encounter;
import org.openmrs.EncounterType;
import org.openmrs.Obs;
import org.openmrs.Patient;
import org.openmrs.Person;
import org.openmrs.Visit;
import org.openmrs.VisitType;

import static org.junit.Assert.*;
import static org.openmrs.module.fua.web.controller.OutpatientNote.*;

public class OutpatientNoteTest {

	private Visit visit;
	private Encounter note;

	@Before
	public void prepare() {
		visit = new Visit();
		visit.setPatient(new Patient(9001));
		visit.setVisitType(new VisitType());
		visit.getVisitType().setUuid(AMBULATORY);
		visit.setEncounters(new LinkedHashSet<>());
		note = addNote();
	}

	private Encounter addNote() {
		Encounter encounter = new Encounter();
		encounter.setEncounterType(new EncounterType());
		encounter.getEncounterType().setUuid(NOTE);
		encounter.setPatient(visit.getPatient());
		encounter.setDiagnoses(new LinkedHashSet<>());
		encounter.setObs(new LinkedHashSet<>());
		visit.addEncounter(encounter);
		return encounter;
	}

	private Concept coded(String uuid, String code, String label) {
		Concept c = new Concept();
		c.setUuid(uuid);
		if (label != null) c.setFullySpecifiedName(new ConceptName(label, new Locale("es")));
		if (code != null) c.setShortName(new ConceptName(code, new Locale("es")));
		return c;
	}

	private Obs answer(String question, Concept value) {
		Obs obs = new Obs();
		obs.setPerson(visit.getPatient());
		obs.setConcept(coded(question, null, null));
		obs.setValueCoded(value);
		note.addObs(obs);
		return obs;
	}

	private Diagnosis diagnose(int id, int rank, String code) {
		Concept concept = coded("test-" + id, code, "Diagnóstico " + id);
		Diagnosis dx = new Diagnosis(note, new CodedOrFreeText(concept, null, null),
		        ConditionVerificationStatus.PROVISIONAL, rank, visit.getPatient());
		dx.setDiagnosisId(id);
		note.getDiagnoses().add(dx);
		return dx;
	}

	private Obs type(int id, String answer) {
		Obs obs = answer(DIAGNOSIS_TYPE, coded(answer, null, null));
		obs.setFormField("visit-notes", "tipo-dx-test-" + id);
		return obs;
	}

	private Map<String, Object> result() {
		Map<String, Object> values = new LinkedHashMap<>();
		addTo(note, values);
		return values;
	}

	@SuppressWarnings("unchecked")
	private List<Map<String, String>> rows() {
		return (List<Map<String, String>>) result().get("diagnoses");
	}

	@Test
	public void preservesTheSpanishShortCodeWithoutParsingDescriptions() {
		Concept service = coded("qa", "056", "000 - texto que no corresponde al código");
		answer(SERVICE, service);
		answer(SERVICE, service);
		answer(SERVICE, coded("other", "301", "Ignorado")).setVoided(true);
		assertEquals("056", result().get("serviceCode"));
		answer(SERVICE, coded("second", "306", "Alternativa"));
		assertNull(result().get("serviceCode"));
	}

	@Test
	public void ignoresFreeTextAndUnrelatedQuestions() {
		answer("other", coded("qa", "301", "Otra pregunta"));
		answer(SERVICE, null).setValueText("056 - texto sin codificar");
		assertTrue(result().isEmpty());
	}

	@Test
	public void preservesRecordedCodesFromTheSameEncounterInClinicalOrder() throws Exception {
		diagnose(3, 2, "Z019");
		diagnose(2, 2, "Z001").setCertainty(ConditionVerificationStatus.CONFIRMED);
		diagnose(1, 1, "Z000");
		diagnose(4, 1, "A000").setVoided(true);
		type(3, REPEATED);
		type(1, PRESUMPTIVE);
		type(2, DEFINITIVE);
		type(1, REPEATED).setVoided(true);
		List<Map<String, String>> data = rows();
		assertEquals(3, data.size());
		for (int i = 0; i < 3; i++) {
			Map<String, String> row = data.get(i);
			assertEquals(3, row.size());
			assertEquals(Arrays.asList("Z000", "Z001", "Z019").get(i), row.get("code"));
			assertEquals("Diagnóstico " + (i + 1), row.get("description"));
			assertEquals(Arrays.asList("P", "D", "R").get(i), row.get("type"));
		}
	}

	@Test
	public void doesNotGuessPOrRFromCertaintyOrReuseUnlinkedMarks() {
		diagnose(1, 1, "Z000");
		type(2, REPEATED);
		type(1, PRESUMPTIVE).setFormField("wrong", "tipo-dx-test-1");
		assertFalse(rows().get(0).containsKey("type"));
		type(1, REPEATED);
		assertEquals("R", rows().get(0).get("type"));
		type(1, PRESUMPTIVE);
		assertFalse(rows().get(0).containsKey("type"));
	}

	@Test
	public void restrictsTheNoteToOneActiveEncounterForTheSameOutpatient() {
		assertSame(note, find(visit));
		Encounter second = addNote();
		assertNull(find(visit));
		second.setVoided(true);
		assertSame(note, find(visit));
		visit.getVisitType().setUuid("hospitalization");
		assertNull(find(visit));
		visit.getVisitType().setUuid(AMBULATORY);
		note.setPatient(new Patient(9002));
		assertNull(find(visit));
	}

	@Test
	public void rejectsInconsistentOrderingOrDuplicateCodes() {
		diagnose(1, 2, "Z000");
		assertNull(rows());
		Diagnosis main = diagnose(2, 1, "Z000");
		assertNull(rows());
		main.setVoided(true);
		diagnose(3, 1, "Z001");
		assertEquals(2, rows().size());
		diagnose(4, 1, "Z019");
		assertNull(rows());
	}

	@Test
	public void doesNotMakeAnIncompleteListWhenThePaperIsFull() {
		for (int i = 1; i <= 5; i++) diagnose(i, Math.min(i, 2), "Z00" + i);
		assertEquals(5, rows().size());
		diagnose(6, 2, "Z006");
		assertNull(rows());
	}

	@Test
	public void doesNotCopyAnUncodedMissingRetiredOrForeignDiagnosis() {
		Diagnosis dx = diagnose(1, 1, "Z000");
		dx.setPatient(new Patient(9999));
		assertNull(rows());
		dx.setPatient(note.getPatient());
		dx.getDiagnosis().getCoded().setRetired(true);
		assertNull(rows());
		dx.setDiagnosis(new CodedOrFreeText(null, null, "texto libre"));
		assertNull(rows());
	}

	@Test
	public void serializesOnlyTheCodedDiagnosisForOneOutpatientNote() throws Exception {
		diagnose(5, 1, "Z001");
		Method build = FuaController.class.getDeclaredMethod("buildEncounterPayloads", Visit.class);
		build.setAccessible(true);
		List<?> encounters = (List<?>) build.invoke(new FuaController(), visit);
		assertEquals(rows(), ((Map<?, ?>) encounters.get(0)).get("diagnoses"));
		addNote();
		assertFalse(build.invoke(new FuaController(), visit).toString().contains("diagnoses"));
	}

	@Test
	public void keepsAllThreeDigitsOfACourseOfLifeCode() {
		answer(SERVICE, coded("qa", "301", "Servicio de prueba"));
		assertEquals("301", result().get("serviceCode"));
	}

	@Test
	public void doesNotAcceptAServiceLabelAsACode() {
		answer(SERVICE, coded("qa", null, "056 - Prueba"));
		assertNull(result().get("serviceCode"));
	}

	@Test
	public void rejectsMismatchedPatientOrEncounterReferences() {
		Diagnosis dx = diagnose(4, 1, "Z019");
		dx.setEncounter(new Encounter());
		assertNull(rows());
		Obs wrong = answer(SERVICE, coded("qa", "301", "Prueba"));
		wrong.setPerson(new Patient(9999));
		assertNull(result().get("serviceCode"));
	}

	@Test
	public void exposesWhetherTheDateOfBirthIsEstimatedWithoutGuessingAMissingFlag() throws Exception {
		Method build = FuaController.class.getDeclaredMethod("buildPersonPayload", Person.class);
		build.setAccessible(true);
		Person subject = new Person();
		for (Boolean estimate : Arrays.asList(true, false, null)) {
			subject.setBirthdateEstimated(estimate);
			Map<?, ?> person = (Map<?, ?>) build.invoke(new FuaController(), subject);
			assertTrue(person.containsKey("birthdateEstimated"));
			assertEquals(estimate, person.get("birthdateEstimated"));
		}
	}
}
