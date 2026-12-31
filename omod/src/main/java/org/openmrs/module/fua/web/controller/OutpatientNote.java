package org.openmrs.module.fua.web.controller;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.openmrs.Concept;
import org.openmrs.ConceptName;
import org.openmrs.Diagnosis;
import org.openmrs.Encounter;
import org.openmrs.Obs;
import org.openmrs.Visit;

/** A single outpatient visit note. Do not combine providers' notes or infer discharge diagnoses. */
final class OutpatientNote {

	// Visit and encounter metadata from sihsalus-content, coded questions from the shared visit note.
	static final String AMBULATORY = "b1f0e8a1-9c5d-4f0e-8892-81f3140fbc09";
	static final String NOTE = "d7151f82-c1f3-4152-a605-2f9ea7414a79";
	static final String SERVICE = "34630b86-5106-4aea-8382-f55c02e4ba2c";
	static final String DIAGNOSIS_TYPE = "2d53d39f-c93f-4128-8f7c-1bb45b498497";
	static final String PRESUMPTIVE = "4f59cf03-f888-4d34-a5dc-f24269b1945d";
	static final String DEFINITIVE = "2c60a8f6-1787-41be-8434-30ebeb5656ff";
	static final String REPEATED = "6f653861-8469-4dfa-a0b5-2804f1cfc527";
	private static final Pattern SERVICE_CODE = Pattern.compile("[0-9]{3}");
	private static final Pattern DIAGNOSIS_CODE = Pattern.compile("[A-Z][0-9]{2}[A-Z0-9]{1,3}");

	private OutpatientNote() {
	}

	static Encounter find(Visit visit) {
		if (visit.getVisitType() == null || !AMBULATORY.equals(visit.getVisitType().getUuid())
		        || visit.getPatient() == null) return null;
		Encounter note = null;
		for (Encounter encounter : visit.getEncounters()) {
			if (encounter == null || Boolean.TRUE.equals(encounter.getVoided()) || encounter.getEncounterType() == null
			        || !NOTE.equals(encounter.getEncounterType().getUuid())) continue;
			if (note != null || !visit.getPatient().equals(encounter.getPatient())) return null;
			note = encounter;
		}
		return note;
	}

	static void addTo(Encounter note, Map<String, Object> result) {
		String service = serviceCode(note);
		if (service != null) result.put("serviceCode", service);
		List<Map<String, String>> diagnoses = diagnoses(note);
		if (!diagnoses.isEmpty()) result.put("diagnoses", diagnoses);
	}

	private static boolean active(Encounter note, Obs obs, String question) {
		return obs != null && !Boolean.TRUE.equals(obs.getVoided()) && obs.getConcept() != null
		        && note.getPatient().equals(obs.getPerson()) && question.equals(obs.getConcept().getUuid());
	}

	private static String serviceCode(Encounter note) {
		String code = null;
		for (Obs obs : note.getObs()) {
			if (!active(note, obs, SERVICE)) continue;
			String value = spanishName(obs.getValueCoded(), true);
			if (value == null || !SERVICE_CODE.matcher(value).matches() || (code != null && !code.equals(value))) return null;
			code = value;
		}
		return code;
	}

	// OCL publishes a Spanish short code and a fully specified label. Do not parse display strings.
	private static String spanishName(Concept concept, boolean shortName) {
		if (concept == null || Boolean.TRUE.equals(concept.getRetired())) return null;
		String result = null;
		for (ConceptName name : concept.getNames()) {
			if (name == null || Boolean.TRUE.equals(name.getVoided()) || name.getLocale() == null
			        || !"es".equals(name.getLocale().getLanguage())
			        || !Boolean.TRUE.equals(shortName ? name.isShort() : name.isFullySpecifiedName())) continue;
			if (name.getName() == null || name.getName().trim().isEmpty()) return null;
			String value = name.getName().trim();
			if (result != null && !result.equals(value)) return null;
			result = value;
		}
		return result;
	}

	// PROVISIONAL covers both P and R. Only the explicit answer for this coded diagnosis identifies the type.
	private static String diagnosisType(Encounter note, String uuid) {
		String type = null;
		for (Obs obs : note.getObs()) {
			if (!active(note, obs, DIAGNOSIS_TYPE) || !"visit-notes".equals(obs.getFormFieldNamespace())
			        || !("tipo-dx-" + uuid).equals(obs.getFormFieldPath())) continue;
			if (obs.getValueCoded() == null || Boolean.TRUE.equals(obs.getValueCoded().getRetired())) return null;
			String value = obs.getValueCoded().getUuid();
			String mark = PRESUMPTIVE.equals(value) ? "P" : DEFINITIVE.equals(value) ? "D" : REPEATED.equals(value) ? "R" : null;
			if (mark == null || (type != null && !type.equals(mark))) return null;
			type = mark;
		}
		return type;
	}

	private static List<Map<String, String>> diagnoses(Encounter note) {
		List<Diagnosis> ordered = new ArrayList<>();
		int primary = 0;
		for (Diagnosis dx : note.getDiagnoses()) {
			if (dx == null || Boolean.TRUE.equals(dx.getVoided())) continue;
			if (!note.equals(dx.getEncounter()) || !note.getPatient().equals(dx.getPatient()) || dx.getDiagnosis() == null || dx.getRank() == null
			        || dx.getRank() < 1 || dx.getDiagnosisId() == null) return Collections.emptyList();
			if (dx.getRank() == 1) primary++;
			ordered.add(dx);
		}
		// The visit note has one primary diagnosis. Do not replace it with a secondary one or truncate a list.
		if (primary != 1 || ordered.size() > 5) return Collections.emptyList();
		ordered.sort(Comparator.comparing(Diagnosis::getRank).thenComparing(Diagnosis::getDiagnosisId));
		Set<String> seen = new HashSet<>();
		List<Map<String, String>> rows = new ArrayList<>();
		for (Diagnosis dx : ordered) {
			Concept concept = dx.getDiagnosis().getCoded();
			String code = spanishName(concept, true);
			String label = spanishName(concept, false);
			if (code == null || !DIAGNOSIS_CODE.matcher(code).matches() || label == null
			        || !seen.add(code)) return Collections.emptyList();
			Map<String, String> row = new LinkedHashMap<>();
			row.put("code", code);
			row.put("description", label);
			String type = diagnosisType(note, concept.getUuid());
			if (type != null) row.put("type", type);
			rows.add(row);
		}
		return rows;
	}
}
