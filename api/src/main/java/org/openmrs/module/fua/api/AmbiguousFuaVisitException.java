package org.openmrs.module.fua.api;

import org.openmrs.api.APIException;

/** The request is inactive, ambiguous or has changed since it was selected. */
public final class AmbiguousFuaVisitException extends APIException {

	private static final long serialVersionUID = 1L;

	public AmbiguousFuaVisitException() {
		super("Unable to identify one current FUA request");
	}
}
