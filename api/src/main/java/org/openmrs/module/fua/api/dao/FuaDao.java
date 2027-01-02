package org.openmrs.module.fua.api.dao;

import org.hibernate.LockMode;
import org.hibernate.Query;
import org.openmrs.module.fua.Fua;
import org.openmrs.module.fua.api.AmbiguousFuaVisitException;
import org.openmrs.module.fua.api.FuaSelection;
import org.apache.commons.lang3.StringUtils;
import org.openmrs.module.fua.FuaEstado;
import org.openmrs.api.db.hibernate.DbSession;
import org.openmrs.api.db.hibernate.DbSessionFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Date;
import java.util.List;
import java.util.Objects;

@Repository("fua.FuaDao")
public class FuaDao {
	
	@Autowired
	private DbSessionFactory sessionFactory;
	
	private DbSession getSession() {
		return sessionFactory.getCurrentSession();
	}
	
	@SuppressWarnings("unchecked")
	public List<Fua> getAllFuas() {
		return getSession().createCriteria(Fua.class).list();
	}
	
	public Fua getFua(Integer fuaId) {
		return (Fua) getSession().get(Fua.class, fuaId);
	}
	
	public Fua saveFua(Fua fua) {
		getSession().saveOrUpdate(fua);
		return fua;
	}
	
	public void purgeFua(Fua fua) {
		getSession().delete(fua);
	}
	
	/*public void updateEstado(Integer fuaId, Integer nuevoEstadoId) {
		Fua fua = getFua(fuaId);
		FuaEstado fuaEstado = fuaEstadoService.getEstado(nuevoEstadoId);
		if (fua != null) {
			fua.setFuaEstado(fuaEstado);
			saveFua(fua);
		}
	}*/
	
	public Fua getFuaByUuid(String uuid) {
		return (Fua) getSession().createQuery("FROM Fua f WHERE f.uuid = :uuid").setParameter("uuid", uuid).uniqueResult();
	}
	
    // A hidden or cancelled request may have been updated later than the selected row.
    public Fua getFuaByVisitUuid(String visitUuid) {
        List<Object[]> matches = visitRows(visitUuid, false, true);
        if (matches.isEmpty()) {
            return null;
        }
        if (matches.size() > 1) {
            throw new AmbiguousFuaVisitException();
        }
        Fua only = checkedRow(matches.get(0));
        if (!FuaSelection.isCurrent(only)) {
            throw new AmbiguousFuaVisitException();
        }
        return only;
    }

    @SuppressWarnings("unchecked")
    private List<Object[]> visitRows(String visitUuid, boolean forUpdate, boolean visitOnly) {
        // Hibernate can reuse a stale managed entity even for SELECT FOR UPDATE. Check the
        // scalar columns from the same SQL result. A separate refresh can see an older snapshot.
        Query query = getSession().createQuery(
                "SELECT f, f.version, f.activo, f.fuaEstado.id, f.fuaGeneratorUuid, f.uuid, f.visitUuid, "
                        + "e.nombre, e.activo FROM Fua f LEFT JOIN f.fuaEstado e WHERE f.visitUuid = :visitUuid "
                        + "ORDER BY f.id");
        query.setParameter("visitUuid", visitUuid);
        if (forUpdate) {
            query.setLockMode("f", LockMode.PESSIMISTIC_WRITE);
        }
        if (visitOnly) {
            query.setMaxResults(2);
        }
        return query.list();
    }

    private Fua checkedRow(Object[] row) {
        Fua record = (Fua) row[0];
        FuaEstado status = record.getFuaEstado();
        if (status == null || !Objects.equals(record.getVersion(), row[1]) || !Objects.equals(record.getActivo(), row[2])
                || !Objects.equals(status.getId(), row[3]) || !Objects.equals(record.getFuaGeneratorUuid(), row[4])
                || !Objects.equals(record.getUuid(), row[5]) || !Objects.equals(record.getVisitUuid(), row[6])
                || !Objects.equals(status.getNombre(), row[7]) || !Objects.equals(status.getActivo(), row[8])) {
            throw new AmbiguousFuaVisitException();
        }
        return record;
    }

    public Fua getSelectedFua(FuaSelection selection, boolean forUpdate) {
        if (selection == null || StringUtils.isBlank(selection.visitUuid)) {
            throw new AmbiguousFuaVisitException();
        }
        // Consider every row for this visit, including rows outside the user's filters.
        Fua current = null;
        for (Object[] row : visitRows(selection.visitUuid, forUpdate, false)) {
            Fua record = checkedRow(row);
            if (FuaSelection.isCurrent(record)) {
                if (current != null) {
                    throw new AmbiguousFuaVisitException();
                }
                current = record;
            } else if (StringUtils.isNotBlank(selection.fuaGeneratorUuid)
                    && selection.fuaGeneratorUuid.equals(record.getFuaGeneratorUuid())) {
                // The same stored document cannot safely identify two distinct requests.
                throw new AmbiguousFuaVisitException();
            }
        }
        selection.requireMatch(current);
        return current;
    }

	@SuppressWarnings("unchecked")
	public List<Fua> getFuasFiltrados(String estadoNombre, LocalDate fechaInicio, LocalDate fechaFin, int offset, int limit) {
		String hql = "SELECT f FROM Fua f";
		
		if (estadoNombre != null) {
			hql += " JOIN f.fuaEstado fe";
		}
		hql += " WHERE 1=1";
		
		if (estadoNombre != null) {
			hql += " AND fe.nombre = :estado";
		}
		if (fechaInicio != null) {
			hql += " AND f.fechaCreacion >= :inicio";
		}
		if (fechaFin != null) {
			hql += " AND f.fechaCreacion <= :fin";
		}
		
		Query query = getSession().createQuery(hql);
		
		if (estadoNombre != null)
			query.setParameter("estado", estadoNombre);
		if (fechaInicio != null)
			query.setParameter("inicio", toDate(fechaInicio));
		if (fechaFin != null)
			query.setParameter("fin", toDate(fechaFin));
		
		query.setFirstResult(offset);
		query.setMaxResults(limit);
		
		return query.getResultList();
	}
	
	@SuppressWarnings("unchecked")
	public List<Fua> getFuasByPatientUuid(String patientUuid) {
		String hql = "SELECT f FROM Fua f, org.openmrs.Visit v "
		        + "WHERE f.visitUuid = v.uuid AND v.patient.uuid = :patientUuid "
		        + "ORDER BY f.fechaCreacion DESC";
		return getSession().createQuery(hql).setParameter("patientUuid", patientUuid).list();
	}

	private Date toDate(LocalDate localDate) {
		return localDate == null ? null : Date.from(localDate.atStartOfDay(ZoneId.systemDefault()).toInstant());
	}
}
