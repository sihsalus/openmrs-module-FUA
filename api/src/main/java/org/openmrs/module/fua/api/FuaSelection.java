package org.openmrs.module.fua.api;

import java.util.List;

import org.apache.commons.lang3.StringUtils;
import org.openmrs.module.fua.Fua;
import org.openmrs.module.fua.FuaEstado;

/**
 * Snapshot of the row selected by the user. Only compare these identifiers to persisted data. In
 * particular, never use the supplied generator UUID when building a remote request.
 */
public final class FuaSelection {

    public Integer id;

    public String uuid;

    public String visitUuid;

    public Integer version;

    public Integer estadoId;

    public String fuaGeneratorUuid;

    public static boolean isCurrent(Fua row) {
        FuaEstado state = row.getFuaEstado();
        if (!Boolean.TRUE.equals(row.getActivo()) || state == null || !Boolean.TRUE.equals(state.getActivo())
                || StringUtils.isBlank(state.getNombre())) {
            return false;
        }
        String name = state.getNombre().trim();
        return !"CANCELADO".equalsIgnoreCase(name) && !"ANULADO".equalsIgnoreCase(name);
    }

    public static boolean isIssued(FuaEstado status) {
        String name = status == null ? "" : StringUtils.trimToEmpty(status.getNombre());
        return "EMITIDO".equalsIgnoreCase(name) || "DESCARGADO".equalsIgnoreCase(name);
    }

    /** Never assume an installation's numeric identifier or pick the first of two possible targets. */
    public static FuaEstado issuedStatus(List<FuaEstado> catalogue) {
        FuaEstado result = null;
        for (FuaEstado status : catalogue) {
            if (isIssued(status) && Boolean.TRUE.equals(status.getActivo())) {
                if (result != null) {
                    throw new AmbiguousFuaVisitException();
                }
                result = status;
            }
        }
        if (result == null || result.getId() == null) {
            throw new AmbiguousFuaVisitException();
        }
        return result;
    }

    public void requireMatch(Fua row) {
        if (row == null || !isCurrent(row) || id == null || !id.equals(row.getId()) || StringUtils.isBlank(uuid)
                || !uuid.equals(row.getUuid()) || StringUtils.isBlank(visitUuid) || !visitUuid.equals(row.getVisitUuid())
                || version == null || !version.equals(row.getVersion()) || estadoId == null
                || !estadoId.equals(row.getFuaEstado().getId()) || StringUtils.isBlank(fuaGeneratorUuid)
                || !fuaGeneratorUuid.equals(row.getFuaGeneratorUuid())) {
            throw new AmbiguousFuaVisitException();
        }
    }
}
