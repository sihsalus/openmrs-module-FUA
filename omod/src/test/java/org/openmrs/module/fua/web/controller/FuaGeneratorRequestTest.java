package org.openmrs.module.fua.web.controller;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.openmrs.User;
import org.openmrs.Visit;
import org.openmrs.api.VisitService;
import org.openmrs.module.fua.api.FuaVersionService;
import org.openmrs.api.AdministrationService;
import org.openmrs.api.APIException;
import org.openmrs.api.context.Context;
import org.openmrs.api.context.ServiceContext;
import org.openmrs.api.context.UserContext;
import org.openmrs.module.fua.Fua;
import org.openmrs.module.fua.FuaConfig;
import org.openmrs.module.fua.api.AmbiguousFuaVisitException;
import org.openmrs.module.fua.api.FuaService;
import org.openmrs.module.fua.FuaEstado;
import org.openmrs.module.fua.api.FuaSelection;
import org.openmrs.module.fua.api.FuaEstadoService;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.filter.CharacterEncodingFilter;
import org.springframework.util.FileCopyUtils;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.client.HttpClientErrorException;

import static org.junit.Assert.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Capture real controller request construction; no network or patient data is used. */
public class FuaGeneratorRequestTest {

    private static final String RESULT_ID = "12345678-1234-4000-8000-000000000000";
    private String response = "{\"uuid\":\"" + RESULT_ID + "\",\"results\":[]}";
    private AdministrationService previousAdministration;
    private final List<HttpEntity<?>> requests = new ArrayList<>();
    private final List<String> urls = new ArrayList<>();
    private String header = "X-Synthetic-Fua";
    private String token = "synthetic-token-one";
    private boolean failTransport;
    private byte[] generatorPdf;
    private MediaType generatorPdfContentType = MediaType.APPLICATION_PDF;

    @Before
    public void setUp() throws Exception {
        generatorPdf = FileCopyUtils.copyToByteArray(getClass().getResourceAsStream("/fua-synthetic.pdf"));
        try {
            previousAdministration = ServiceContext.getInstance().getAdministrationService();
        } catch (APIException notConfigured) {
            previousAdministration = null;
        }
        AdministrationService administration = (AdministrationService) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] { AdministrationService.class }, (proxy, method, args) -> {
                    if (!"getGlobalProperty".equals(method.getName())) {
                        throw new AssertionError("Unexpected administration operation");
                    }
                    String key = (String) args[0];
                    if (FuaConfig.FUA_GENERATOR_HEADER_NAME_GP.equals(key)) return header;
                    if (FuaConfig.FUA_GENERATOR_HEADER_VALUE_GP.equals(key)) return token;
                    if (FuaConfig.FUA_GENERATOR_URL_GP.equals(key)) return "https://generator.example.invalid";
                    if (FuaConfig.FUA_GENERATOR_IDENTIFIER.equals(key)) return "synthetic-format";
                    throw new AssertionError("Unexpected configuration property");
                });
        ServiceContext.getInstance().setAdministrationService(administration);
        Context.setUserContext(new UserContext(null) {
            @Override
            public User getAuthenticatedUser() { return new User(100); }
            @Override
            public boolean isAuthenticated() { return true; }
            @Override
            public boolean hasPrivilege(String privilege) {
                return "Read Fua".equals(privilege) || "Manage Fua".equals(privilege)
                        || "Update Fua".equals(privilege);
            }
        });
    }

    @After
    public void tearDown() {
        Context.clearUserContext();
        ServiceContext.getInstance().setAdministrationService(previousAdministration);
    }

    @Test
    public void everyGeneratorFlowUsesCurrentConfiguredAuthentication() throws Exception {
        Fua fua = new Fua();
        fua.setFuaGeneratorUuid("synthetic-generator-id");
        fua.setPayload("{}");
        FuaController controller = controllerFor(fua);
        FuaRedirectionController formats = new FuaRedirectionController();
        formats.restTemplate = recordingTransport();

        assertEquals(HttpStatus.OK, formats.redirectFuaFormatGetRequest().getStatusCode());
        assertEquals(HttpStatus.OK, formats.redirectFuaRequest("Synthetic", "Synthetic",
                new MockMultipartFile("formatPayload", "synthetic.txt", "text/plain", new byte[] { 1 })).getStatusCode());
        assertEquals(HttpStatus.OK, formats.redirectFuaFormatRenderRequest("synthetic-format").getStatusCode());
        assertEquals(HttpStatus.OK, controller.renderVisitInfo("synthetic-visit", "synthetic-format").getStatusCode());
        assertEquals(HttpStatus.OK, controller.renderFua("synthetic-visit").getStatusCode());
        assertEquals(HttpStatus.OK, controller.generateFuaPDF("synthetic-visit").getStatusCode());
        Method create = FuaController.class.getDeclaredMethod("generarFuadeFuaGenerator", String.class);
        create.setAccessible(true);
        assertEquals(RESULT_ID, create.invoke(controller, fua.getPayload()));

        assertEquals(7, requests.size());
        for (HttpEntity<?> request : requests) {
            assertEquals("synthetic-token-one", request.getHeaders().getFirst("X-Synthetic-Fua"));
        }
        assertTrue(urls.contains("https://generator.example.invalid/ws/FUAFromVisit/synthetic-generator-id/generatePDF"));
        header = "Authorization";
        token = "Bearer synthetic-token-two";
        assertEquals(HttpStatus.OK, controller.generateFuaPDF("synthetic-visit").getStatusCode());
        assertEquals("Bearer synthetic-token-two", requests.get(7).getHeaders().getFirst("Authorization"));
        assertFalse(requests.get(7).getHeaders().containsKey("X-Synthetic-Fua"));
    }

    @Test
    public void formatFailuresDoNotExposeUpstreamBodiesOrCredentials() throws Exception {
        failTransport = true;
        FuaRedirectionController formats = new FuaRedirectionController();
        formats.restTemplate = recordingTransport();
        List<ResponseEntity<String>> responses = new ArrayList<>();
        responses.add(formats.redirectFuaFormatGetRequest());
        responses.add(formats.redirectFuaRequest("Synthetic", "Synthetic",
                new MockMultipartFile("formatPayload", new byte[] { 1 })));
        responses.add(formats.redirectFuaFormatRenderRequest("synthetic-format"));
        for (ResponseEntity<String> response : responses) {
            assertEquals(HttpStatus.BAD_GATEWAY, response.getStatusCode());
            assertFalse(response.getBody().contains("synthetic-sensitive-upstream"));
            assertFalse(response.getBody().contains(token));
        }
    }

    @Test
    public void visitPreviewWritesUtf8Bytes() throws Exception {
        Fua fua = new Fua();
        fua.setFuaGeneratorUuid("synthetic-generator-id");
        assertUtf8Preview(controllerFor(fua), "/module/fua/RenderFUA/synthetic-visit");
    }

    @Test
    public void formatPreviewWritesUtf8Bytes() throws Exception {
        FuaRedirectionController formats = new FuaRedirectionController();
        formats.restTemplate = recordingTransport();
        assertUtf8Preview(formats, "/FUAFormat/synthetic-format/render");
    }

    private void assertUtf8Preview(Object controller, String path) throws Exception {
        response = "<p>Atención · Ñawi – Núñez</p>";
        // Check the bytes too. The servlet filter can report UTF-8 even when Spring wrote Latin-1.
        MockMvcBuilders.standaloneSetup(controller)
                .addFilters(new CharacterEncodingFilter("UTF-8", true))
                .setMessageConverters(new StringHttpMessageConverter())
                .build()
                .perform(post(path).accept(MediaType.TEXT_HTML))
                .andExpect(status().isOk())
                .andExpect(content().bytes(response.getBytes(StandardCharsets.UTF_8)))
                .andExpect(content().contentType("text/html;charset=UTF-8"));
    }

    @Test
    public void pdfDownloadPreservesGeneratorBytesAndAttachmentHeaders() throws Exception {
        generatorPdfContentType = MediaType.APPLICATION_OCTET_STREAM;
        Fua fua = new Fua();
        fua.setFuaGeneratorUuid("synthetic-generator-id");
        ResponseEntity<byte[]> result = controllerFor(fua).generateFuaPDF("synthetic-visit");

        assertEquals(HttpStatus.OK, result.getStatusCode());
        assertArrayEquals(generatorPdf, result.getBody());
        assertEquals(MediaType.APPLICATION_PDF, result.getHeaders().getContentType());
        assertEquals(generatorPdf.length, result.getHeaders().getContentLength());
        assertEquals("attachment; filename=\"FUA-synthetic-visit.pdf\"", result.getHeaders().getFirst("Content-Disposition"));
    }

    @Test
    public void pdfDownloadRejectsMissingEmptyAndHtmlGeneratorBodies() throws Exception {
        Fua fua = new Fua();
        fua.setFuaGeneratorUuid("synthetic-generator-id");
        FuaController controller = controllerFor(fua);
        byte[] html = ("<html>synthetic-sensitive-data " + token + "</html>").getBytes(StandardCharsets.UTF_8);
        for (byte[] invalid : new byte[][] { null, new byte[0], html }) {
            generatorPdf = invalid;
            ResponseEntity<byte[]> result = controller.generateFuaPDF("synthetic-visit");
            assertEquals(HttpStatus.BAD_GATEWAY, result.getStatusCode());
            assertEquals(MediaType.TEXT_PLAIN, result.getHeaders().getContentType());
            assertNull(result.getHeaders().getFirst("Content-Disposition"));
            String message = new String(result.getBody(), StandardCharsets.UTF_8);
            assertFalse(message.contains("synthetic-sensitive-data"));
            assertFalse(message.contains(token));
        }
    }

    @Test
    public void pdfDownloadPreservesMissingFuaAndGeneratorErrorStatuses() throws Exception {
        assertEquals(HttpStatus.NOT_FOUND, controllerFor(null).generateFuaPDF("synthetic-visit").getStatusCode());
        Fua fua = new Fua();
        FuaController controller = controllerFor(fua);
        assertEquals(HttpStatus.BAD_REQUEST, controller.generateFuaPDF("synthetic-visit").getStatusCode());
        fua.setFuaGeneratorUuid("synthetic-generator-id");
        failTransport = true;
        assertEquals(HttpStatus.BAD_REQUEST, controller.generateFuaPDF("synthetic-visit").getStatusCode());
    }

    @Test
    public void failedRegenerationDoesNotWriteAVersionOrChangeTheExistingDocument() throws Exception {
        Fua existing = new Fua();
        existing.setPayload("{\"example\":1}");
        existing.setFuaGeneratorUuid("original");
        List<String> writes = new ArrayList<>();
        FuaController controller = controllerFor(existing);
        inject(controller, "fuaService", FuaService.class, (proxy, method, args) -> {
            if ("getFuaByVisitUuid".equals(method.getName())) return existing;
            if ("saveFua".equals(method.getName())) {
                writes.add("saved:" + existing.getFuaGeneratorUuid());
                return existing;
            }
            throw new AssertionError(method.getName());
        });
        inject(controller, "fuaVersionService", FuaVersionService.class, (proxy, method, args) -> {
            writes.add("previous:" + existing.getFuaGeneratorUuid() + ":" + existing.getPayload());
            return null;
        });

        VisitService previous;
        try {
            previous = ServiceContext.getInstance().getVisitService();
        } catch (APIException unavailable) {
            previous = null;
        }
        Visit visit = new Visit();
        visit.setEncounters(new java.util.LinkedHashSet<>());
        ServiceContext.getInstance().setVisitService((VisitService) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] { VisitService.class }, (proxy, method, args) -> visit));
        try {
            failTransport = true;
            ResponseEntity<?> failure = controller.generateFuaFromVisit("example");
            assertEquals(HttpStatus.BAD_REQUEST, failure.getStatusCode());
            assertFalse(failure.getBody().toString().contains(token));
            failTransport = false;
            String valid = response;
            for (String invalid : new String[] { "{}", "{\"uuid\":null}", "{\"uuid\":42}", "{\"uuid\":\"\"}",
                    "{\"uuid\":\"not-a-document\"}", "broken" }) {
                response = invalid;
                assertTrue(controller.generateFuaFromVisit("example").getStatusCode().is5xxServerError());
                assertTrue(writes.isEmpty());
                assertEquals("{\"example\":1}", existing.getPayload());
                assertEquals("original", existing.getFuaGeneratorUuid());
            }
            response = valid;
            assertEquals(HttpStatus.OK, controller.generateFuaFromVisit("example").getStatusCode());
            assertEquals(java.util.Arrays.asList("previous:original:{\"example\":1}", "saved:" + RESULT_ID), writes);
            assertNotEquals("{\"example\":1}", existing.getPayload());
        } finally {
            ServiceContext.getInstance().setVisitService(previous);
        }
    }

    @Test
    public void ambiguousVisitStopsEveryVisitBasedDocumentActionBeforeTransportOrWrites() throws Exception {
        FuaController controller = controllerFor(null);
        inject(controller, "fuaService", FuaService.class, (proxy, method, args) -> {
            assertEquals("getFuaByVisitUuid", method.getName());
            throw new AmbiguousFuaVisitException();
        });
        VisitService previous;
        try {
            previous = ServiceContext.getInstance().getVisitService();
        } catch (APIException unavailable) {
            previous = null;
        }
        Visit visit = new Visit();
        visit.setEncounters(new java.util.LinkedHashSet<>());
        ServiceContext.getInstance().setVisitService((VisitService) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] { VisitService.class }, (proxy, method, args) -> visit));
        try {
            assertAmbiguous(controller.renderFua("synthetic"));
            assertAmbiguous(controller.generateFuaPDF("synthetic"));
            assertAmbiguous(controller.renderVisitInfo("synthetic", "test-format"));
            assertAmbiguous(controller.generateFuaFromVisit("synthetic"));
            assertTrue(requests.isEmpty());
        } finally {
            ServiceContext.getInstance().setVisitService(previous);
        }
    }

    @Test
    public void selectedPreviewAndPdfUseThePersistedDocumentAndRecheckEachResponse() throws Exception {
        Fua stored = new Fua();
        stored.setFuaGeneratorUuid("stored-document");
        FuaSelection selected = new FuaSelection();
        FuaController controller = controllerFor(stored);
        List<Object> reads = new ArrayList<>();
        inject(controller, "fuaService", FuaService.class, (proxy, method, args) -> {
            assertEquals("getSelectedFua", method.getName());
            assertSame(selected, args[0]);
            reads.add(args[0]);
            return stored;
        });
        response = "<p>Ñawi</p>";
        ResponseEntity<String> preview = controller.renderSelectedFua(selected);
        assertEquals(response, preview.getBody());
        assertEquals("no-store", preview.getHeaders().getCacheControl());
        assertEquals(2, reads.size());
        assertArrayEquals(generatorPdf, controller.downloadSelectedFua(selected).getBody());
        assertEquals(4, reads.size());
        assertEquals(2, urls.size());
        assertTrue(urls.get(0).endsWith("/stored-document/render"));
        assertTrue(urls.get(1).endsWith("/stored-document/generatePDF"));
    }

    @Test
    public void discardsBothDocumentsIfTheSelectionChangesDuringTheRemoteCall() throws Exception {
        Fua stored = new Fua();
        stored.setFuaGeneratorUuid("stored-document");
        FuaController controller = controllerFor(stored);
        FuaSelection selected = new FuaSelection();
        assertAmbiguous(controller.renderSelectedFua(null));
        assertAmbiguous(controller.downloadSelectedFua(null));
        assertTrue(requests.isEmpty());
        List<Object> reads = new ArrayList<>();
        inject(controller, "fuaService", FuaService.class, (proxy, method, args) -> {
            assertEquals("getSelectedFua", method.getName());
            reads.add(args[0]);
            if (reads.size() % 2 == 0) throw new AmbiguousFuaVisitException();
            return stored;
        });
        assertAmbiguous(controller.renderSelectedFua(selected));
        assertAmbiguous(controller.downloadSelectedFua(selected));
        assertEquals(2, requests.size());
        assertEquals(4, reads.size());
    }

    @Test
    public void onlyConfirmsTheSelectedRowWithOneActiveIssuedState() throws Exception {
        FuaController controller = controllerFor(null);
        FuaSelection selected = new FuaSelection();
        List<FuaEstado> catalogue = new ArrayList<>();
        List<Object> updates = new ArrayList<>();
        FuaEstado issued = new FuaEstado();
        issued.setId(17);
        issued.setNombre("EMITIDO");
        issued.setActivo(true);
        inject(controller, "fuaEstadoService", FuaEstadoService.class, (proxy, method, args) -> {
            assertEquals("getAllEstados", method.getName());
            return catalogue;
        });
        inject(controller, "fuaService", FuaService.class, (proxy, method, args) -> {
            assertEquals("issueSelectedFua", method.getName());
            assertSame(selected, args[0]);
            assertSame(issued, args[1]);
            updates.add(args[0]);
            return null;
        });
        assertAmbiguous(controller.issueSelectedFua(selected));
        assertTrue(updates.isEmpty());
        catalogue.add(issued);
        ResponseEntity<Void> result = controller.issueSelectedFua(selected);
        assertEquals(HttpStatus.NO_CONTENT, result.getStatusCode());
        assertEquals("no-store", result.getHeaders().getCacheControl());
        catalogue.add(issued);
        assertAmbiguous(controller.issueSelectedFua(selected));
        assertEquals(1, updates.size());
        assertTrue(requests.isEmpty());
    }

    private static void assertAmbiguous(ResponseEntity<?> response) {
        assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
        assertEquals("no-store", response.getHeaders().getCacheControl());
        assertFalse(response.hasBody());
    }

    private void inject(FuaController controller, String name, Class<?> type, java.lang.reflect.InvocationHandler handler)
            throws Exception {
        Field service = FuaController.class.getDeclaredField(name);
        service.setAccessible(true);
        service.set(controller, Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { type }, handler));
    }

    private FuaController controllerFor(Fua fua) throws Exception {
        FuaController controller = new FuaController();
        Field service = FuaController.class.getDeclaredField("fuaService");
        service.setAccessible(true);
        service.set(controller, Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { FuaService.class },
                (proxy, method, args) -> fua));
        controller.restTemplate = recordingTransport();
        return controller;
    }

    private RestTemplate recordingTransport() {
        return new RestTemplate() {
            @Override
            public <T> ResponseEntity<T> exchange(String url, HttpMethod method, HttpEntity<?> request,
                    Class<T> type, Object... variables) {
                return record(url, request, type);
            }

            @Override
            public <T> ResponseEntity<T> postForEntity(String url, Object request, Class<T> type, Object... variables) {
                return record(url, (HttpEntity<?>) request, type);
            }

            private <T> ResponseEntity<T> record(String url, HttpEntity<?> request, Class<T> type) {
                requests.add(request);
                urls.add(url);
                if (failTransport) {
                    throw new HttpClientErrorException(HttpStatus.BAD_REQUEST, "synthetic-sensitive-upstream",
                            ("synthetic-sensitive-upstream " + token).getBytes(java.nio.charset.StandardCharsets.UTF_8),
                            java.nio.charset.StandardCharsets.UTF_8);
                }
                if (type == byte[].class) {
                    return ResponseEntity.ok().contentType(generatorPdfContentType).body(type.cast(generatorPdf));
                }
                return new ResponseEntity<>(type.cast(response), HttpStatus.OK);
            }
        };
    }
}
