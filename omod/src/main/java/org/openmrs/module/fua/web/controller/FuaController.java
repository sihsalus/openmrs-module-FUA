package org.openmrs.module.fua.web.controller;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

import javax.servlet.http.HttpSession;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.openmrs.Encounter;
import org.openmrs.EncounterProvider;
import org.openmrs.EncounterRole;
import org.openmrs.EncounterType;
import org.openmrs.Location;
import org.openmrs.Obs;
import org.openmrs.Patient;
import org.openmrs.PatientIdentifier;
import org.openmrs.Person;
import org.openmrs.PersonAttribute;
import org.openmrs.PersonName;
import org.openmrs.Provider;
import org.openmrs.User;
import org.openmrs.Visit;
import org.openmrs.VisitType;
import org.openmrs.api.context.Context;
import org.openmrs.module.fua.web.utils.FuaAccess;
import org.openmrs.module.fua.web.utils.FuaGeneratorHeaders;
import org.openmrs.messagesource.MessageSourceService;
import org.openmrs.module.fua.Fua;
import org.openmrs.module.fua.FuaEstado;
import org.openmrs.module.fua.FuaConfig;
import org.openmrs.module.fua.api.AmbiguousFuaVisitException;
import org.openmrs.module.fua.api.FuaEstadoService;
import org.openmrs.module.fua.api.FuaService;
import org.openmrs.module.fua.api.FuaSelection;
import org.openmrs.module.fua.api.FuaVersionService;
import org.openmrs.web.WebConstants;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Controller;
import org.springframework.ui.ModelMap;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriUtils;


import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

import com.fasterxml.jackson.databind.ObjectMapper;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.core.JsonProcessingException;   // ← la excepción
import org.apache.commons.lang3.StringUtils;

@Controller
@RequestMapping(value = "/module/fua")
public class FuaController {

    private static final String PDF_SIGNATURE = "%PDF-";

    protected RestTemplate restTemplate = new RestTemplate();
	
	protected final Log log = LogFactory.getLog(getClass());
	
	@Autowired
	private FuaService fuaService;

	@Autowired
	private FuaEstadoService fuaEstadoService;

	@Autowired
	private FuaVersionService fuaVersionService;
	
	/*@Autowired
	private UserService userService;*/
	
	private final String FORM_VIEW = "/module/fua/pages/addFua";
	
	private static <T> ResponseEntity<T> ambiguousVisit() {
		return ResponseEntity.status(HttpStatus.CONFLICT).header(HttpHeaders.CACHE_CONTROL, "no-store").build();
	}

	@RequestMapping(method = RequestMethod.GET)
	public String onGet(ModelMap model, @RequestParam(value = "fuaId", required = false) Integer fuaId) {
        FuaAccess.require(FuaConfig.READ_FUA_PRIVILEGE);
		Fua fua = (fuaId != null) ? fuaService.getFua(fuaId) : new Fua();
		model.addAttribute("fua", fua);
		model.addAttribute("fuas", fuaService.getAllFuas());
		model.addAttribute("fuaEstados", fuaEstadoService.getAllEstados());
		return FORM_VIEW;
	}
	
	@RequestMapping(method = RequestMethod.POST)
	public String onPost(HttpSession httpSession, @ModelAttribute("fua") Fua fua, BindingResult errors,
	        @RequestParam(required = false, value = "action") String action) {
        FuaAccess.require("purge".equals(action) ? FuaConfig.DELETE_FUA_PRIVILEGE : FuaConfig.MANAGE_FUA_PRIVILEGE);
		
		MessageSourceService mss = Context.getMessageSourceService();
		
		if (errors.hasErrors()) {
			return FORM_VIEW;
		}
		
		if (!Context.isAuthenticated()) {
			errors.reject("fua.auth.required");
		} else if ("purge".equals(action)) {
			try {
				fuaService.purgeFua(fua);
				httpSession.setAttribute(WebConstants.OPENMRS_MSG_ATTR, "fua.delete.success");
			}
			catch (Exception ex) {
				httpSession.setAttribute(WebConstants.OPENMRS_ERROR_ATTR, "fua.delete.failure");
				log.error("FUA request failed");
			}
		} else {
			fuaService.saveFua(fua);
			httpSession.setAttribute(WebConstants.OPENMRS_MSG_ATTR, "fua.saved");
		}
		return "redirect:/module/fua";
	}
	
	@RequestMapping(value = "/list", method = RequestMethod.GET, produces = "application/json")
	@ResponseBody
	public List<Fua> getAllFuas() {
        FuaAccess.require(FuaConfig.READ_FUA_PRIVILEGE);
		log.info("Llamada a /module/fua/list");
		return fuaService.getAllFuas();
	}

	@RequestMapping(value = "/uuid/{uuid}", method = RequestMethod.GET, produces = "application/json")
	@ResponseBody
	public ResponseEntity<?> getFuaByUuid(@PathVariable("uuid") String uuid) {
        FuaAccess.require(FuaConfig.READ_FUA_PRIVILEGE);
		Fua fua = fuaService.getFuaByUuid(uuid);

        if (fua == null) {
			return ResponseEntity.status(HttpStatus.NOT_FOUND).body("FUA no encontrado.");
		}

		return ResponseEntity.ok(fua);
	}



	@RequestMapping(
			value    = "/visitInfo/{visitUuid}/generator/{identifierFormat}",
			method   = RequestMethod.POST,
			produces = MediaType.APPLICATION_JSON_VALUE)
	@ResponseBody
	public ResponseEntity<?> renderVisitInfo(
			@PathVariable String visitUuid,
			@PathVariable String identifierFormat) {
        FuaAccess.require(FuaConfig.MANAGE_FUA_PRIVILEGE);
        FuaAccess.require(FuaConfig.READ_FUA_PRIVILEGE);

		try {
			/* 1. Buscamos el FUA ------------------------------------------------ */
			Fua fua = fuaService.getFuaByVisitUuid(visitUuid);
			if (fua == null) {
				return ResponseEntity.status(HttpStatus.NOT_FOUND)
						.body("FUA no encontrado para visitUuid: " + visitUuid);
			}

			/* 2. Construimos el body para el microservicio --------------------- */
			Map<String, Object> requestBody = new HashMap<>();

			requestBody.put("payload", 
					StringUtils.isBlank(fua.getPayload()) 
						? null 
						: new ObjectMapper().readTree(fua.getPayload()));

			requestBody.put("schemaType", "xd");
			requestBody.put("outputType", "xd");
			requestBody.put("createdBy", "Fua-user");
			requestBody.put("FUAFormatFromSchemaId", identifierFormat);

			/* 3. Construimos la nueva URL -------------------------------------- */
			String baseUrl = getFuaGeneratorBaseUrl();
			String remoteUrl = baseUrl + "/ws/FUAFromVisit";

			/* 4. Headers -------------------------------------------------------- */
			HttpHeaders headers = FuaGeneratorHeaders.create();
			headers.setContentType(MediaType.APPLICATION_JSON);

			HttpEntity<Map<String, Object>> entity = new HttpEntity<>(requestBody, headers);


			/* 5. Llamada POST al microservicio --------------------------------- */
			ResponseEntity<String> remoteResp = restTemplate.exchange(
					remoteUrl,
					HttpMethod.POST,
					entity,
					String.class);

			/* 6. Devolvemos el JSON recibido ----------------------------------- */
			return ResponseEntity.status(remoteResp.getStatusCode())
					.contentType(MediaType.APPLICATION_JSON)
					.body(remoteResp.getBody());

		} catch (AmbiguousFuaVisitException conflict) {
			return ambiguousVisit();
		} catch (Exception ex) {
			return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
					.body("No se pudo completar la solicitud FUA.");
		}
	}





	@RequestMapping(value = "/patient/{patientUuid}", method = RequestMethod.GET, produces = "application/json")
	@ResponseBody
	public ResponseEntity<?> getFuasByPatientUuid(@PathVariable("patientUuid") String patientUuid) {
        FuaAccess.require(FuaConfig.READ_FUA_PRIVILEGE);
		List<Fua> fuas = fuaService.getFuasByPatientUuid(patientUuid);
		return ResponseEntity.ok(fuas);
	}

	@RequestMapping(value = "/id/{id}", method = RequestMethod.GET, produces = "application/json")
	@ResponseBody
	public ResponseEntity<?> getFuaById(@PathVariable("id") Integer id) {
        FuaAccess.require(FuaConfig.READ_FUA_PRIVILEGE);
		Fua fua = fuaService.getFuaById(id);

		if (fua == null) {
			return ResponseEntity.status(HttpStatus.NOT_FOUND).body("FUA no encontrado por el Id: " + id);
		}

		return ResponseEntity.ok(fua);
	}




	@RequestMapping(value = "/solicitudes", method = RequestMethod.GET, produces = "application/json")
	@ResponseBody
	public ResponseEntity<?> getSolicitudesFUA(
			@RequestParam(value = "status", required = false) String estado,
			@RequestParam(value = "fechaInicio", required = false) String fechaInicioStr,
			@RequestParam(value = "fechaFin", required = false) String fechaFinStr,
			@RequestParam(value = "page", defaultValue = "1") int page,
			@RequestParam(value = "size", defaultValue = "10") int size
	) {
        FuaAccess.require(FuaConfig.READ_FUA_PRIVILEGE);
		DateTimeFormatter formatter = DateTimeFormatter.ISO_LOCAL_DATE;
		LocalDate fechaInicio = null;
		LocalDate fechaFin = null;

		try {
			if (fechaInicioStr != null) {
				fechaInicio = LocalDate.parse(fechaInicioStr, formatter);
			}
			if (fechaFinStr != null) {
				fechaFin = LocalDate.parse(fechaFinStr, formatter);
			}
		} catch (Exception e) {
			return ResponseEntity.badRequest().body("Formato de fecha inválido. Use yyyy-MM-dd");
		}

		List<Fua> resultados = fuaService.getFuasFiltrados(estado, fechaInicio, fechaFin, page, size);
		return ResponseEntity.ok(resultados);
	}


	/*@ModelAttribute("users")
	protected List<User> getUsers() {
		return userService.getAllUsers();
	}*/
	
	// Nuevo endpoint
	@RequestMapping(value = "/generateFromVisit/{visitUuid}", method = RequestMethod.POST, produces = "application/json")
	@ResponseBody
	public ResponseEntity<?> generateFuaFromVisit(@PathVariable String visitUuid) {
        FuaAccess.require(FuaConfig.MANAGE_FUA_PRIVILEGE);
        FuaAccess.require(FuaConfig.READ_FUA_PRIVILEGE);
		try {
            FuaGeneratorHeaders.create(); // Validate configuration before persisting a previous version.
			
			log.info("Generando FUA desde visita");

			Visit visit = Context.getVisitService().getVisitByUuid(visitUuid);

			// Autenticación segura desde runtime.properties
			if (visit == null) {
				log.warn("No se pudo obtener la visita");
				return ResponseEntity.status(HttpStatus.NOT_FOUND).body("No se pudo obtener la visita.");
			}

			String payload = new ObjectMapper().writeValueAsString(buildVisitPayload(visit));

			Fua fua = fuaService.getFuaByVisitUuid(visitUuid);
			FuaEstado pending = fua == null ? fuaEstadoService.getEstado(1) : null;

			// Wait for the new document before versioning or mutating a managed OpenMRS object.
			// In particular, the recovery reader refuses new documents while serving existing ones.
			String generatorUuid = generarFuadeFuaGenerator(payload);
			if (fua == null) {
				fua = new Fua();
				fua.setName("FUA");
				fua.setVisitUuid(visitUuid);
				fua.setFuaEstado(pending);
			} else {
				fuaVersionService.saveFuaVersion(fua, "GenerateFromVisit");
			}
			fua.setPayload(payload);
			fua.setFuaGeneratorUuid(generatorUuid);
			fuaService.saveFua(fua);

			log.info("FUA generado desde visita");
			return ResponseEntity.ok(fua);

		} catch (AmbiguousFuaVisitException conflict) {
			return ambiguousVisit();
		} catch (HttpClientErrorException | HttpServerErrorException ex) {
			log.error("FUA request failed");
			return ResponseEntity.status(ex.getStatusCode()).body("No se pudo completar la solicitud FUA.");
		} catch (Exception e) {
			log.error("FUA request failed");
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
			        .body("No se pudo completar la solicitud FUA.");
		}
	}


	private Map<String, Object> buildVisitPayload(Visit visit) {
		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("uuid", visit.getUuid());
		payload.put("auditInfo", buildAuditInfoPayload(visit));
		payload.put("patient", buildPatientPayload(visit.getPatient()));
		payload.put("sisInsuranceNumber", VisitSisCoverage.activeNumber(visit));
		payload.put("visitType", buildVisitTypePayload(visit.getVisitType()));
		payload.put("location", buildLocationPayload(visit.getLocation()));
		payload.put("startDatetime", formatDate(visit.getStartDatetime()));
		payload.put("stopDatetime", formatDate(visit.getStopDatetime()));
		payload.put("encounters", buildEncounterPayloads(visit));
		return payload;
	}

	private Map<String, Object> buildAuditInfoPayload(Visit visit) {
		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("creator", buildUserPayload(visit.getCreator()));
		payload.put("dateCreated", formatDate(visit.getDateCreated()));
		payload.put("changedBy", buildUserPayload(visit.getChangedBy()));
		payload.put("dateChanged", formatDate(visit.getDateChanged()));
		return payload;
	}

	private Map<String, Object> buildUserPayload(User user) {
		if (user == null) {
			return null;
		}

		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("uuid", user.getUuid());
		payload.put("display", user.getDisplayString());
		return payload;
	}

	private Map<String, Object> buildPatientPayload(Patient patient) {
		if (patient == null) {
			return null;
		}

		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("uuid", patient.getUuid());

		List<Map<String, Object>> identifiers = new ArrayList<>();
		for (PatientIdentifier identifier : patient.getIdentifiers()) {
			if (identifier == null || identifier.getVoided()) {
				continue;
			}

			Map<String, Object> identifierPayload = new LinkedHashMap<>();
			identifierPayload.put("identifier", identifier.getIdentifier());
			identifierPayload.put("uuid", identifier.getUuid());

			Map<String, Object> identifierTypePayload = new LinkedHashMap<>();
			if (identifier.getIdentifierType() != null) {
				identifierTypePayload.put("name", identifier.getIdentifierType().getName());
				identifierTypePayload.put("uuid", identifier.getIdentifierType().getUuid());
			}
			identifierPayload.put("identifierType", identifierTypePayload);
			identifiers.add(identifierPayload);
		}
		payload.put("identifiers", identifiers);
		payload.put("person", buildPersonPayload(patient.getPerson()));
		return payload;
	}

	private Map<String, Object> buildPersonPayload(Person person) {
		if (person == null) {
			return null;
		}

		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("age", person.getAge());
		payload.put("birthdate", formatDate(person.getBirthdate()));
		payload.put("birthdateEstimated", person.getBirthdateEstimated());
		payload.put("display", person.getPersonName() != null ? person.getPersonName().getFullName() : person.getUuid());
		payload.put("gender", person.getGender());
		payload.put("uuid", person.getUuid());
		payload.put("preferredName", buildPersonNamePayload(person.getPersonName()));

		List<Map<String, Object>> attributes = new ArrayList<>();
		for (PersonAttribute attribute : person.getAttributes()) {
			if (attribute == null || attribute.getVoided()) {
				continue;
			}

			Map<String, Object> attributePayload = new LinkedHashMap<>();
			attributePayload.put("value", attribute.getValue());

			Map<String, Object> attributeTypePayload = new LinkedHashMap<>();
			if (attribute.getAttributeType() != null) {
				attributeTypePayload.put("uuid", attribute.getAttributeType().getUuid());
				attributeTypePayload.put("display", attribute.getAttributeType().getName());
			}
			attributePayload.put("attributeType", attributeTypePayload);
			attributes.add(attributePayload);
		}
		payload.put("attributes", attributes);
		return payload;
	}

	private Map<String, Object> buildPersonNamePayload(PersonName personName) {
		if (personName == null) {
			return null;
		}

		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("uuid", personName.getUuid());
		payload.put("preferred", personName.getPreferred());
		payload.put("givenName", personName.getGivenName());
		payload.put("middleName", personName.getMiddleName());
		payload.put("familyName", personName.getFamilyName());
		payload.put("familyName2", personName.getFamilyName2());
		return payload;
	}

	private Map<String, Object> buildVisitTypePayload(VisitType visitType) {
		if (visitType == null) {
			return null;
		}

		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("uuid", visitType.getUuid());
		payload.put("name", visitType.getName());
		payload.put("display", visitType.getName());
		return payload;
	}

	private Map<String, Object> buildLocationPayload(Location location) {
		if (location == null) {
			return null;
		}

		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("uuid", location.getUuid());
		payload.put("name", location.getName());
		payload.put("display", location.getDisplayString());
		payload.put("ipress", VisitIpress.from(location));
		return payload;
	}

	private List<Map<String, Object>> buildEncounterPayloads(Visit visit) {
		List<Map<String, Object>> encounters = new ArrayList<>();
		Encounter outpatientNote = OutpatientNote.find(visit);
		for (Encounter encounter : visit.getEncounters()) {
			if (encounter == null || encounter.getVoided()) {
				continue;
			}

			Map<String, Object> encounterPayload = new LinkedHashMap<>();
			encounterPayload.put("encounterDatetime", formatDate(encounter.getEncounterDatetime()));
			EncounterType type = encounter.getEncounterType();
			if (type != null) {
				Map<String, String> encounterType = new LinkedHashMap<>();
				encounterType.put("uuid", type.getUuid());
				// The legacy renderer selects "Triaje" by name and calls toFixed on a
				// localized string. Keep observations intact and identify the type by UUID.
				encounterType.put("display", type.getName());
				encounterPayload.put("encounterType", encounterType);
			}
			encounterPayload.put("encounterProviders", buildEncounterProviderPayloads(encounter));
			encounterPayload.put("obs", buildObsPayloads(encounter));
			if (encounter.equals(outpatientNote)) OutpatientNote.addTo(encounter, encounterPayload);
			encounters.add(encounterPayload);
		}
		return encounters;
	}

	private List<Map<String, Object>> buildEncounterProviderPayloads(Encounter encounter) {
		List<Map<String, Object>> encounterProviders = new ArrayList<>();
		for (EncounterProvider encounterProvider : encounter.getEncounterProviders()) {
			if (encounterProvider == null || encounterProvider.getVoided()) {
				continue;
			}

			Map<String, Object> encounterProviderPayload = new LinkedHashMap<>();
			encounterProviderPayload.put("uuid", encounterProvider.getUuid());
			encounterProviderPayload.put("display", buildEncounterProviderDisplay(encounterProvider));
			encounterProviderPayload.put("encounterRole", buildEncounterRolePayload(encounterProvider.getEncounterRole()));
			encounterProviderPayload.put("provider", buildProviderPayload(encounterProvider.getProvider()));
			encounterProviders.add(encounterProviderPayload);
		}
		return encounterProviders;
	}

	private String buildEncounterProviderDisplay(EncounterProvider encounterProvider) {
		if (encounterProvider.getProvider() == null) {
			return encounterProvider.getUuid();
		}

		String providerName = encounterProvider.getProvider().getName();
		if (encounterProvider.getEncounterRole() == null) {
			return providerName;
		}
		return encounterProvider.getEncounterRole().getName() + ": " + providerName;
	}

	private Map<String, Object> buildEncounterRolePayload(EncounterRole encounterRole) {
		if (encounterRole == null) {
			return null;
		}

		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("uuid", encounterRole.getUuid());
		payload.put("display", encounterRole.getName());
		return payload;
	}

	private Map<String, Object> buildProviderPayload(Provider provider) {
		if (provider == null) {
			return null;
		}

		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("uuid", provider.getUuid());
		payload.put("display", provider.getName());
		payload.put("identifier", provider.getIdentifier());
		payload.put("person", buildProviderPersonPayload(provider.getPerson()));
		return payload;
	}

	private Map<String, Object> buildProviderPersonPayload(Person person) {
		if (person == null) {
			return null;
		}

		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("uuid", person.getUuid());
		payload.put("display", person.getPersonName() != null ? person.getPersonName().getFullName() : person.getUuid());

		List<Map<String, Object>> attributes = new ArrayList<>();
		for (PersonAttribute attribute : person.getAttributes()) {
			if (attribute == null || attribute.getVoided()) {
				continue;
			}

			Map<String, Object> attributePayload = new LinkedHashMap<>();
			attributePayload.put("uuid", attribute.getUuid());
			attributePayload.put("value", attribute.getValue());

			Map<String, Object> attributeTypePayload = new LinkedHashMap<>();
			if (attribute.getAttributeType() != null) {
				attributeTypePayload.put("uuid", attribute.getAttributeType().getUuid());
				attributeTypePayload.put("display", attribute.getAttributeType().getName());
			}
			attributePayload.put("attributeType", attributeTypePayload);
			attributes.add(attributePayload);
		}
		payload.put("attributes", attributes);
		return payload;
	}

	private List<Map<String, Object>> buildObsPayloads(Encounter encounter) {
		List<Map<String, Object>> observations = new ArrayList<>();
		for (Obs obs : encounter.getObs()) {
			if (obs == null || obs.getVoided()) {
				continue;
			}

			Map<String, Object> obsPayload = new LinkedHashMap<>();
			obsPayload.put("uuid", obs.getUuid());

			Map<String, Object> conceptPayload = new LinkedHashMap<>();
			if (obs.getConcept() != null) {
				conceptPayload.put("uuid", obs.getConcept().getUuid());
				conceptPayload.put("display", obs.getConcept().getDisplayString());
			}
			obsPayload.put("concept", conceptPayload);
			obsPayload.put("value", obs.getValueAsString(Context.getLocale()));
			observations.add(obsPayload);
		}
		return observations;
	}

	private String formatDate(Date date) {
		if (date == null) {
			return null;
		}

		SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ");
		dateFormat.setTimeZone(TimeZone.getDefault());
		return dateFormat.format(date);
	}


	@RequestMapping(value = "/estado/update/{fuaId}", method = RequestMethod.PUT, consumes = "application/json", produces = "application/json")
	@ResponseBody
	public ResponseEntity<?> actualizarEstadoFua(@PathVariable Integer fuaId, @RequestBody Map<String, Object> body) {
        FuaAccess.require(FuaConfig.UPDATE_FUA_PRIVILEGE);
        FuaAccess.require(FuaConfig.READ_FUA_PRIVILEGE);
		try {
			if (!Context.isAuthenticated()) {
				return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Debe autenticarse para actualizar el estado del FUA.");
			}

			/*log.info("Cambiando estado del FUA ID: " + fuaId);

			Fua fua = fuaService.getFua(fuaId);
			if (fua == null) {
				return ResponseEntity.status(HttpStatus.NOT_FOUND).body("FUA no encontrado con ID: " + fuaId);
			}*/

			if (!body.containsKey("estadoId")) {
				return ResponseEntity.badRequest().body("El cuerpo de la solicitud debe incluir 'estadoId'");
			}

			Integer nuevoEstadoId;
			try {
				nuevoEstadoId = (Integer) body.get("estadoId");
			} catch (ClassCastException e) {
				// Si viene como Double (por defecto en JSON), lo convertimos a Integer
				Double estadoDouble = (Double) body.get("estadoId");
				nuevoEstadoId = estadoDouble.intValue();
			}
			
            FuaEstado nuevoEstado = fuaEstadoService.getEstado(nuevoEstadoId);
            Fua fua = fuaService.updateEstadoFua(fuaId, nuevoEstado);
            return ResponseEntity.ok(fua);
		} catch (AmbiguousFuaVisitException conflict) {
			return ambiguousVisit();
		} catch (Exception e) {
			log.error("FUA request failed");
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Error interno al actualizar el estado del FUA.");
		}
	}

    @RequestMapping(value = "/solicitudes/emitir", method = RequestMethod.PUT, consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    public ResponseEntity<Void> issueSelectedFua(@RequestBody FuaSelection selection) {
        FuaAccess.require(FuaConfig.UPDATE_FUA_PRIVILEGE);
        FuaAccess.require(FuaConfig.READ_FUA_PRIVILEGE);
        try {
            FuaEstado issued = FuaSelection.issuedStatus(fuaEstadoService.getAllEstados());
            fuaService.issueSelectedFua(selection, issued);
            return ResponseEntity.noContent().header(HttpHeaders.CACHE_CONTROL, "no-store").build();
        } catch (AmbiguousFuaVisitException conflict) {
            return ambiguousVisit();
        } catch (Exception error) {
            log.error("Could not confirm FUA status");
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).header(HttpHeaders.CACHE_CONTROL, "no-store").build();
        }
    }

	// Método para obtener la URL base del generador FUA
	private String getFuaGeneratorBaseUrl() {
		String url = Context.getAdministrationService()
				.getGlobalProperty(FuaConfig.FUA_GENERATOR_URL_GP);
		
		if (org.apache.commons.lang3.StringUtils.isBlank(url)) {
			url = FuaConfig.FUA_GENERATOR_URL_DEFAULT;
			log.warn("Global property " + FuaConfig.FUA_GENERATOR_URL_GP 
					+ " not set, using default: " + url);
		}
		
		return url;
	}

	@RequestMapping(
			value = "/RenderFUA/{visitUuid}",
			method = RequestMethod.POST,
			produces = MediaType.TEXT_HTML_VALUE
	)
	@ResponseBody
    public ResponseEntity<String> renderFua(@PathVariable String visitUuid) {
        FuaAccess.require(FuaConfig.READ_FUA_PRIVILEGE);
        return renderFua(visitUuid, null);
    }

    @RequestMapping(value = "/solicitudes/vista", method = RequestMethod.POST,
            consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.TEXT_HTML_VALUE)
    @ResponseBody
    public ResponseEntity<String> renderSelectedFua(@RequestBody FuaSelection selection) {
        FuaAccess.require(FuaConfig.READ_FUA_PRIVILEGE);
        if (selection == null) {
            return ambiguousVisit();
        }
        return renderFua(selection.visitUuid, selection);
    }

    private ResponseEntity<String> renderFua(String visitUuid, FuaSelection selection) {
        try {
            Fua fua = selection == null ? fuaService.getFuaByVisitUuid(visitUuid) : fuaService.getSelectedFua(selection);

			
			if (fua == null) {
				return ResponseEntity
						.status(HttpStatus.NOT_FOUND)
						.body("<h2>No existe FUA para esta visita</h2>");
			}

			if (StringUtils.isBlank(fua.getFuaGeneratorUuid())) {
				return ResponseEntity
						.status(HttpStatus.BAD_REQUEST)
						.body("<h2>El FUA no tiene UUID del generador</h2>");
			}

			// 2️⃣ Construir URL remota
			String baseUrl = getFuaGeneratorBaseUrl();
			String remoteUrl = baseUrl
					+ "/ws/FUAFromVisit/"
					+ UriUtils.encodePathSegment(fua.getFuaGeneratorUuid(), StandardCharsets.UTF_8)
					+ "/render";


			// 3️⃣ Headers
			HttpHeaders headers = FuaGeneratorHeaders.create();

			HttpEntity<String> entity = new HttpEntity<>(headers);


			// 4️⃣ Llamada GET
			ResponseEntity<String> response = restTemplate.exchange(
					remoteUrl,
					HttpMethod.POST,
					entity,
					String.class
			);

			if (!response.getStatusCode().is2xxSuccessful()) {
				return ResponseEntity
						.status(response.getStatusCode())
						.body("<h2>Error renderizando FUA</h2>");
			}

            // Recheck after the remote call. A concurrent cancellation must not release the old bytes.
            if (selection != null) {
                fuaService.getSelectedFua(selection);
            }
			// 5️⃣ Devolver HTML directamente
			return ResponseEntity
					.ok()
					.header(HttpHeaders.CACHE_CONTROL, "no-store")
					.contentType(FuaGeneratorHeaders.HTML_UTF8)
					.body(response.getBody());

		} catch (AmbiguousFuaVisitException conflict) {
			return ambiguousVisit();
		} catch (Exception e) {

			log.error("FUA request failed");

			return ResponseEntity
					.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body("<h2>Error interno renderizando FUA</h2><pre>"
							+ "No se pudo completar la solicitud FUA."
							+ "</pre>");
		}
	}

	@RequestMapping(
			value = "/generatePDF/{visitUuid}",
			method = RequestMethod.POST,
			produces = MediaType.APPLICATION_PDF_VALUE
	)
	@ResponseBody
    public ResponseEntity<byte[]> generateFuaPDF(@PathVariable String visitUuid) {
        FuaAccess.require(FuaConfig.READ_FUA_PRIVILEGE);
        return generateFuaPDF(visitUuid, null);
    }

    @RequestMapping(value = "/solicitudes/pdf", method = RequestMethod.POST,
            consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_PDF_VALUE)
    @ResponseBody
    public ResponseEntity<byte[]> downloadSelectedFua(@RequestBody FuaSelection selection) {
        FuaAccess.require(FuaConfig.READ_FUA_PRIVILEGE);
        if (selection == null) {
            return ambiguousVisit();
        }
        return generateFuaPDF(selection.visitUuid, selection);
    }

    private ResponseEntity<byte[]> generateFuaPDF(String visitUuid, FuaSelection selection) {
        try {
            Fua fua = selection == null ? fuaService.getFuaByVisitUuid(visitUuid) : fuaService.getSelectedFua(selection);
			if (fua == null) {
				return ResponseEntity
						.status(HttpStatus.NOT_FOUND)
						.contentType(MediaType.TEXT_PLAIN)
						.body("No existe FUA para esta visita".getBytes(StandardCharsets.UTF_8));
			}

			if (StringUtils.isBlank(fua.getFuaGeneratorUuid())) {
				return ResponseEntity
						.status(HttpStatus.BAD_REQUEST)
						.contentType(MediaType.TEXT_PLAIN)
						.body("El FUA no tiene UUID del generador".getBytes(StandardCharsets.UTF_8));
			}

			String baseUrl = getFuaGeneratorBaseUrl();
			String remoteUrl = baseUrl
					+ "/ws/FUAFromVisit/"
					+ UriUtils.encodePathSegment(fua.getFuaGeneratorUuid(), StandardCharsets.UTF_8)
					+ "/generatePDF";

			HttpHeaders headers = FuaGeneratorHeaders.create();

			HttpEntity<String> entity = new HttpEntity<>(headers);

			ResponseEntity<byte[]> response = restTemplate.exchange(
					remoteUrl,
					HttpMethod.POST,
					entity,
					byte[].class
			);

			if (!response.getStatusCode().is2xxSuccessful()) {
				return ResponseEntity
						.status(response.getStatusCode())
						.contentType(MediaType.TEXT_PLAIN)
						.body("Error generando PDF de FUA".getBytes(StandardCharsets.UTF_8));
			}

			byte[] pdf = response.getBody();
			if (pdf == null || pdf.length < PDF_SIGNATURE.length()
					|| !PDF_SIGNATURE.equals(new String(pdf, 0, PDF_SIGNATURE.length(), StandardCharsets.US_ASCII))) {
				return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
						.contentType(MediaType.TEXT_PLAIN)
						.body("El generador no devolvió un PDF válido.".getBytes(StandardCharsets.UTF_8));
			}

            // Recheck after the remote call. A concurrent cancellation must not release the old bytes.
            if (selection != null) {
                fuaService.getSelectedFua(selection);
            }
			HttpHeaders responseHeaders = new HttpHeaders();
			responseHeaders.setContentType(MediaType.APPLICATION_PDF);
			responseHeaders.setCacheControl("no-store");
			responseHeaders.setContentLength(pdf.length);
			responseHeaders.set("Content-Disposition", "attachment; filename=\"FUA-" + visitUuid + ".pdf\"");

			return new ResponseEntity<>(pdf, responseHeaders, HttpStatus.OK);

		} catch (AmbiguousFuaVisitException conflict) {
			return ambiguousVisit();
		} catch (HttpClientErrorException | HttpServerErrorException ex) {

			log.error("FUA request failed");

			return ResponseEntity
					.status(ex.getStatusCode())
					.contentType(MediaType.TEXT_PLAIN)
					.body("No se pudo completar la solicitud FUA.".getBytes(StandardCharsets.UTF_8));

		} catch (Exception e) {

			log.error("FUA request failed");

			return ResponseEntity
					.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.contentType(MediaType.TEXT_PLAIN)
					.body(("No se pudo completar la solicitud FUA.")
							.getBytes(StandardCharsets.UTF_8));
		}
	}

	private String getFuaIdentifierBase() {

		String url = Context.getAdministrationService()
				.getGlobalProperty(FuaConfig.FUA_GENERATOR_IDENTIFIER);		
		return url;
	}

	private String generarFuadeFuaGenerator(String payload) {

		try {
			/* 1. Variables -------------------------------------------------- */
			String baseUrl = getFuaGeneratorBaseUrl();
			String remoteUrl = baseUrl + "/ws/FUAFromVisit";
			String identifierFormat= getFuaIdentifierBase();
			
			/* 2. Construimos el body ---------------------------------------- */
			ObjectMapper mapper = new ObjectMapper();

			Map<String, Object> requestBody = new HashMap<>();
			requestBody.put("payload",
					StringUtils.isBlank(payload)
							? null
							: mapper.readTree(payload));

			requestBody.put("schemaType", "xd");
			requestBody.put("outputType", "xd");
			requestBody.put("createdBy", "Fua-user");
			requestBody.put("FUAFormatFromSchemaId", identifierFormat);

			

			/* 3. Headers ------------------------------------------------------ */
			HttpHeaders headers = FuaGeneratorHeaders.create();
			headers.setContentType(MediaType.APPLICATION_JSON);

			HttpEntity<Map<String, Object>> entity =
					new HttpEntity<>(requestBody, headers);


			/* 4. Llamada POST ------------------------------------------------- */
			ResponseEntity<String> response = restTemplate.exchange(
					remoteUrl,
					HttpMethod.POST,
					entity,
					String.class);

			if (!response.getStatusCode().is2xxSuccessful()) {
				throw new RuntimeException(
						"Error microservicio: " + response.getStatusCode());
			}

			JsonNode root = mapper.readTree(response.getBody());

			JsonNode id = root == null ? null : root.get("uuid");
			if (id == null || !id.isTextual() || !id.asText().matches(
			        "(?i)[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}")) {
				throw new IllegalStateException("El generador no devolvió un identificador de documento válido");
			}
			return id.asText();
		} catch (HttpClientErrorException | HttpServerErrorException ex) {
			// The caller preserves the status with a generic message and no upstream content.
			throw ex;
		} catch (Exception e) {
			throw new RuntimeException(
				"No se pudo completar la solicitud FUA.", e);
		}
	}
}
