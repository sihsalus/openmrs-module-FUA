package org.openmrs.module.fua.web.controller;

import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import org.junit.After;
import org.junit.Test;
import org.openmrs.User;
import org.openmrs.api.context.Context;
import org.openmrs.api.context.UserContext;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.beans.factory.xml.XmlBeanDefinitionReader;
import org.springframework.core.annotation.AnnotationAwareOrderComparator;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.handler.SimpleMappingExceptionResolver;
import org.springframework.web.servlet.view.json.MappingJackson2JsonView;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

public class FuaAccessResponseTest {

    @After
    public void clearContext() {
        Context.clearUserContext();
    }

    @Test
    public void anonymousRequestReturns401WithoutExceptionBody() throws Exception {
        assertDenied(false, 401);
    }

    @Test
    public void missingPrivilegeReturns403WithoutExceptionBody() throws Exception {
        assertDenied(true, 403);
    }

    @Test
    public void leavesOtherExceptionsToOpenmrs() {
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertNull(new FuaAccessExceptionResolver().resolveException(new MockHttpServletRequest(), response,
                new FuaRedirectionController(), new IllegalArgumentException("not an access error")));
        assertEquals(200, response.getStatus());
        assertNull(response.getHeader("Cache-Control"));
    }

    private void assertDenied(final boolean authenticated, int expected) throws Exception {
        Context.setUserContext(new UserContext(null) {
            @Override
            public User getAuthenticatedUser() {
                return authenticated ? new User(100) : null;
            }

            @Override
            public boolean isAuthenticated() {
                return authenticated;
            }

            @Override
            public boolean hasPrivilege(String privilege) {
                return false;
            }
        });
        MockMvc mvc = openmrsMvc();
        for (String path : new String[] { "/FUAFormat", "/module/fua/list", "/module/fua/estado/list" }) {
            mvc.perform(get(path).accept(MediaType.APPLICATION_JSON))
                    .andExpect(status().is(expected))
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(content().bytes(new byte[0]));
        }
    }

    private MockMvc openmrsMvc() {
        // OpenMRS openmrs-servlet.xml maps uncaught exceptions to a JSON view at order 100.
        DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
        new XmlBeanDefinitionReader(beans).loadBeanDefinitions("classpath:webModuleApplicationContext.xml");
        List<HandlerExceptionResolver> resolvers =
                new ArrayList<>(beans.getBeansOfType(HandlerExceptionResolver.class).values());
        SimpleMappingExceptionResolver fallback = new SimpleMappingExceptionResolver();
        Properties mappings = new Properties();
        mappings.setProperty("java.lang.Exception", "uncaughtException");
        fallback.setExceptionMappings(mappings);
        fallback.setOrder(100);
        resolvers.add(fallback);
        AnnotationAwareOrderComparator.sort(resolvers);
        MappingJackson2JsonView view = new MappingJackson2JsonView();
        view.setExtractValueFromSingleKeyModel(true);
        return MockMvcBuilders.standaloneSetup(new FuaRedirectionController(), new FuaController(), new FuaEstadoController())
                .setHandlerExceptionResolvers(resolvers)
                .setSingleView(view)
                .build();
    }
}
