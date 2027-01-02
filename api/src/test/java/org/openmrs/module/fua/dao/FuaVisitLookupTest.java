package org.openmrs.module.fua.dao;

import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.openmrs.api.db.hibernate.DbSessionFactory;
import org.openmrs.module.fua.Fua;
import org.openmrs.module.fua.FuaEstado;
import org.openmrs.module.fua.FuaVersion;
import org.openmrs.module.fua.api.FuaSelection;
import org.openmrs.module.fua.api.dao.FuaVersionDao;
import org.openmrs.module.fua.api.impl.FuaServiceImpl;
import org.openmrs.module.fua.api.AmbiguousFuaVisitException;
import org.openmrs.module.fua.api.dao.FuaDao;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.Assert.*;

/** Exercise the actual query, including cancelled rows that do not appear in the inbox. */
public class FuaVisitLookupTest {

    private SessionFactory factory;
    private Session session;
    private final FuaDao dao = new FuaDao();
    private final FuaServiceImpl service = new FuaServiceImpl();

    @Before
    public void setUp() {
        factory = new Configuration()
                .setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
                .setProperty("hibernate.connection.driver_class", "org.h2.Driver")
                .setProperty("hibernate.connection.url", "jdbc:h2:mem:" + UUID.randomUUID())
                .setProperty("hibernate.hbm2ddl.auto", "create-drop")
                .setProperty("hibernate.current_session_context_class", "thread")
                .addAnnotatedClass(Fua.class).addAnnotatedClass(FuaEstado.class)
                .addAnnotatedClass(FuaVersion.class).buildSessionFactory();
        session = factory.getCurrentSession();
        session.beginTransaction();
        ReflectionTestUtils.setField(dao, "sessionFactory", new DbSessionFactory(factory));
        FuaVersionDao versions = new FuaVersionDao();
        ReflectionTestUtils.setField(versions, "sessionFactory", new DbSessionFactory(factory));
        service.setDao(dao);
        service.setVersionDao(versions);
        session.createNativeQuery("INSERT INTO fua_estado (fua_estado_id,uuid,nombre,version,activo) VALUES "
                + "(1,'state-1','PENDIENTE',1,true),(2,'state-2','VALIDACION',1,true),"
                + "(3,'state-3','APROBADO',1,true),(4,'state-4','RECHAZADO',1,true),"
                + "(5,'state-5','EMITIDO',1,true),(6,'state-6','CANCELADO',1,true),"
                + "(7,'state-7','REEMBOLSADO',1,true),(8,'state-8',' Cancelado ',1,true),"
                + "(9,'state-9','PENDIENTE',1,false)").executeUpdate();
    }

    @After
    public void tearDown() {
        if (session != null && session.isOpen() && session.getTransaction().isActive()) session.getTransaction().rollback();
        if (factory != null) factory.close();
    }

    private void add(String visit, String uuid, int state, String updated) {
        session.createNativeQuery("INSERT INTO fua (uuid,visit_uuid,name,fua_estado_id,fecha_actualizacion,version,activo,fua_generator_uuid)"
                + " VALUES (:uuid,:visit,'FUA',:state,:updated,1,true,:document)")
                .setParameter("document", "doc-" + uuid).setParameter("uuid", uuid).setParameter("visit", visit).setParameter("state", state)
                .setParameter("updated", java.sql.Timestamp.valueOf(updated)).executeUpdate();
    }

    @Test
    public void distinguishesNoMatchFromASingleRequestInEachVisit() {
        add("one", "first", 1, "2026-12-01 10:00:00");
        add("other", "second", 1, "2026-12-01 11:00:00");
        assertNull(dao.getFuaByVisitUuid("missing"));
        assertEquals("first", dao.getFuaByVisitUuid("one").getUuid());
        assertEquals("second", dao.getFuaByVisitUuid("other").getUuid());
    }

    @Test(expected = AmbiguousFuaVisitException.class)
    public void doesNotPreferTheMoreRecentlyUpdatedCancelledRequest() {
        add("one", "pending", 1, "2026-12-01 10:00:00");
        add("one", "cancelled", 6, "2026-12-01 11:00:00");
        dao.getFuaByVisitUuid("one");
    }

    @Test(expected = AmbiguousFuaVisitException.class)
    public void identicalUpdateTimesDoNotBreakTheTie() {
        add("one", "first", 1, "2026-12-01 10:00:00");
        add("one", "second", 1, "2026-12-01 10:00:00");
        dao.getFuaByVisitUuid("one");
    }

    private FuaSelection row(String visit, String uuid, int state) {
        add(visit, uuid, state, "2026-12-01 10:00:00");
        FuaSelection selection = new FuaSelection();
        selection.uuid = uuid;
        selection.visitUuid = visit;
        selection.fuaGeneratorUuid = "doc-" + uuid;
        selection.estadoId = state;
        selection.version = 1;
        selection.id = dao.getFuaByUuid(uuid).getId();
        return selection;
    }

    private void rejects(Runnable action) {
        try {
            action.run();
            fail("An unsafe request must not proceed");
        } catch (AmbiguousFuaVisitException expected) {
            // Controlled conflict with no state mutation.
        }
    }

    private long historyCount() {
        return session.createQuery("select count(v) from FuaVersion v", Long.class).uniqueResult();
    }

    @Test
    public void requiresTheSelectedActiveRequestEvenIfTheOtherRequestIsNewer() {
        FuaSelection current = row("one", "selected", 1);
        add("one", "old", 6, "2026-12-01 14:00:00");
        add("one", "older", 8, "2026-12-01 15:00:00");
        assertEquals("selected", service.getSelectedFua(current).getUuid());
        rejects(() -> dao.getFuaByVisitUuid("one"));
        assertEquals(0, historyCount());
    }

    @Test
    public void doesNotSubstituteTheActiveRequestForTheSelectedCancelledOne() {
        FuaSelection cancelled = row("one", "cancelled", 6);
        row("one", "pending", 1);
        rejects(() -> service.getSelectedFua(cancelled));
        rejects(() -> service.issueSelectedFua(cancelled, session.get(FuaEstado.class, 5)));
        assertEquals(0, historyCount());
    }

    @Test
    public void rejectsSoleCancelledAndInactiveRowsAndInactiveStates() {
        for (int state : new int[] { 6, 8, 9 }) {
            FuaSelection selected = row("v" + state, "x" + state, state);
            rejects(() -> service.getSelectedFua(selected));
            rejects(() -> dao.getFuaByVisitUuid(selected.visitUuid));
        }
        FuaSelection inactive = row("one", "inactive", 1);
        session.createNativeQuery("update fua set activo=false where uuid='inactive'").executeUpdate();
        rejects(() -> service.getSelectedFua(inactive));
        rejects(() -> dao.getFuaByVisitUuid("one"));
        assertEquals(0, historyCount());
    }

    @Test
    public void refusesTwoLiveRowsEvenWhenTheSelectionIsExact() {
        FuaSelection current = row("one", "pending", 1);
        row("one", "issued", 5);
        rejects(() -> service.getSelectedFua(current));
        rejects(() -> service.issueSelectedFua(current, session.get(FuaEstado.class, 5)));
        assertEquals(0, historyCount());
    }

    @Test
    public void requiresEveryIdentifierVersionAndStateToMatch() {
        FuaSelection request = row("one", "a", 1);
        FuaSelection other = row("two", "b", 1);
        rejects(() -> service.getSelectedFua(null));
        rejects(() -> service.getSelectedFua(new FuaSelection()));
        request.visitUuid = other.visitUuid;
        rejects(() -> service.getSelectedFua(request));
        request.visitUuid = "one";
        request.uuid = other.uuid;
        rejects(() -> service.getSelectedFua(request));
        request.uuid = "a";
        Integer id = request.id;
        request.id = other.id;
        rejects(() -> service.getSelectedFua(request));
        request.id = id;
        request.fuaGeneratorUuid = other.fuaGeneratorUuid;
        rejects(() -> service.getSelectedFua(request));
        request.fuaGeneratorUuid = "doc-a";
        request.version = 2;
        rejects(() -> service.getSelectedFua(request));
        request.version = 1;
        request.estadoId = 3;
        rejects(() -> service.getSelectedFua(request));
        assertEquals(0, historyCount());
    }

    @Test
    public void rechecksAChangedDocumentInTheSameSession() {
        FuaSelection selected = row("one", "picked", 1);
        assertEquals("doc-picked", service.getSelectedFua(selected).getFuaGeneratorUuid());
        session.createNativeQuery("update fua set fua_generator_uuid='regenerated'").executeUpdate();
        rejects(() -> service.getSelectedFua(selected));
    }

    @Test
    public void issuingCannotUndoACancellationCachedInTheSameSession() {
        FuaSelection selected = row("one", "picked", 1);
        assertEquals("doc-picked", service.getSelectedFua(selected).getFuaGeneratorUuid());
        session.createNativeQuery("update fua set fua_estado_id=6 where uuid='picked'").executeUpdate();
        rejects(() -> service.issueSelectedFua(selected, session.get(FuaEstado.class, 5)));
        session.flush();
        session.clear();
        assertEquals(Integer.valueOf(6), dao.getFua(selected.id).getFuaEstado().getId());
        assertEquals(0, historyCount());
    }

    @Test
    public void twoConfirmationsOfTheSameRevisionWriteOnlyOneHistoryEntry() throws Exception {
        final FuaSelection selected = row("one", "pending", 1);
        session.getTransaction().commit();
        final CyclicBarrier bothSelected = new CyclicBarrier(2);
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Callable<Boolean> issue = () -> {
                Session tx = factory.getCurrentSession();
                tx.beginTransaction();
                try {
                    FuaEstado issued = tx.get(FuaEstado.class, 5);
                    assertEquals(selected.id, service.getSelectedFua(selected).getId());
                    bothSelected.await(10, TimeUnit.SECONDS);
                    service.issueSelectedFua(selected, issued);
                    tx.getTransaction().commit();
                    return true;
                } catch (AmbiguousFuaVisitException conflict) {
                    tx.getTransaction().rollback();
                    return false;
                } finally {
                    if (tx.isOpen() && tx.getTransaction().isActive()) tx.getTransaction().rollback();
                }
            };
            Future<Boolean> first = workers.submit(issue);
            Future<Boolean> second = workers.submit(issue);
            assertNotEquals(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS));
        } finally {
            workers.shutdownNow();
            workers.awaitTermination(5, TimeUnit.SECONDS);
        }
        session = factory.getCurrentSession();
        session.beginTransaction();
        assertEquals(1, historyCount());
        assertEquals(Integer.valueOf(2), dao.getFua(selected.id).getVersion());
        assertEquals(Integer.valueOf(5), dao.getFua(selected.id).getFuaEstado().getId());
    }

    @Test
    public void staleStatusCatalogueCannotIssueAnInactiveState() {
        FuaSelection selected = row("one", "pending", 1);
        assertEquals("PENDIENTE", service.getSelectedFua(selected).getFuaEstado().getNombre());
        session.createNativeQuery("update fua_estado set activo=false where fua_estado_id=1").executeUpdate();
        rejects(() -> service.getSelectedFua(selected));
        rejects(() -> service.issueSelectedFua(selected, session.get(FuaEstado.class, 5)));
        assertEquals(0, historyCount());
    }

    @Test
    public void willNotSendAFileSharedWithACancelledRequest() {
        FuaSelection selected = row("one", "picked", 1);
        row("one", "cancel", 6);
        session.createNativeQuery("update fua set fua_generator_uuid='doc-picked' where uuid='cancel'").executeUpdate();
        rejects(() -> service.getSelectedFua(selected));
    }

    @Test
    public void onlyIssuesTheSelectedPendingRowOnceAndPreservesThePreviousDocument() {
        FuaSelection selected = row("one", "pending", 1);
        row("one", "old", 6);
        FuaEstado issued = session.get(FuaEstado.class, 5);
        rejects(() -> service.updateEstadoFua(selected.id, issued));
        rejects(() -> service.issueSelectedFua(selected, session.get(FuaEstado.class, 3)));
        service.issueSelectedFua(selected, issued);
        session.flush();
        session.clear();
        rejects(() -> service.issueSelectedFua(selected, issued));
        assertEquals(1, historyCount());
        assertEquals(Integer.valueOf(2), dao.getFua(selected.id).getVersion());
        assertEquals(Integer.valueOf(5), dao.getFua(selected.id).getFuaEstado().getId());
        assertEquals(Integer.valueOf(6), dao.getFuaByUuid("old").getFuaEstado().getId());
        FuaVersion history = session.createQuery("from FuaVersion", FuaVersion.class).uniqueResult();
        assertEquals(selected.fuaGeneratorUuid, history.getFuaGeneratorUuid());
        assertEquals(Integer.valueOf(1), history.getFuaEstado().getId());
        assertEquals(selected.version, history.getVersion());
    }

    @Test
    public void printingOtherStatusesNeverOverwritesThem() {
        for (int status : new int[] { 2, 3, 4, 5, 7 }) {
            FuaSelection selected = row("visit" + status, "row" + status, status);
            assertEquals(selected.uuid, service.getSelectedFua(selected).getUuid());
            rejects(() -> service.issueSelectedFua(selected, session.get(FuaEstado.class, 5)));
            assertEquals(Integer.valueOf(status), dao.getFua(selected.id).getFuaEstado().getId());
        }
        assertEquals(0, historyCount());
    }

    @Test
    public void resolvesIssuanceFromTheActiveCatalogueWithoutFixedIds() {
        FuaEstado issued = session.get(FuaEstado.class, 5);
        FuaEstado approved = session.get(FuaEstado.class, 3);
        FuaEstado downloaded = new FuaEstado();
        downloaded.setId(23);
        downloaded.setActivo(true);
        downloaded.setNombre(" Descargado ");
        assertSame(issued, FuaSelection.issuedStatus(java.util.Arrays.asList(approved, issued)));
        assertSame(downloaded, FuaSelection.issuedStatus(java.util.Arrays.asList(approved, downloaded)));
        rejects(() -> FuaSelection.issuedStatus(java.util.Arrays.asList(issued, downloaded)));
        downloaded.setActivo(false);
        rejects(() -> FuaSelection.issuedStatus(java.util.Arrays.asList(approved, downloaded)));
    }
}
