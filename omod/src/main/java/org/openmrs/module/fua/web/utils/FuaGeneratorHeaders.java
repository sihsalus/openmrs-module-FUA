package org.openmrs.module.fua.web.utils;

import java.nio.charset.StandardCharsets;

import org.openmrs.api.AdministrationService;
import org.openmrs.api.context.Context;
import org.openmrs.module.fua.FuaConfig;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

/** Headers for generator requests and HTML previews. */
public final class FuaGeneratorHeaders {
	
	// Spring's StringHttpMessageConverter defaults to Latin-1 for text/html without a charset.
	public static final MediaType HTML_UTF8 = new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8);

	private FuaGeneratorHeaders() {
	}
	
	public static HttpHeaders create() {
		return create(Context.getAdministrationService());
	}
	
	static HttpHeaders create(AdministrationService administration) {
        String name = administration.getGlobalProperty(FuaConfig.FUA_GENERATOR_HEADER_NAME_GP);
        String value = administration.getGlobalProperty(FuaConfig.FUA_GENERATOR_HEADER_VALUE_GP);
        if (name == null || !name.matches("[!#$%&'*+.^_`|~0-9A-Za-z-]+")
                || "Content-Type".equalsIgnoreCase(name) || "Content-Length".equalsIgnoreCase(name)
                || "Transfer-Encoding".equalsIgnoreCase(name) || "Host".equalsIgnoreCase(name)
                || value == null || value.trim().isEmpty() || !value.equals(value.trim())
                || value.chars().anyMatch(c -> c < 32 || c > 126)) {
            throw new IllegalStateException("FUA generator authentication is not configured correctly");
        }
        HttpHeaders headers = new HttpHeaders();
        headers.set(name, value);
        return headers;
    }
}
