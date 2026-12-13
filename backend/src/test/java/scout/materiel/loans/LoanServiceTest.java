package scout.materiel.loans;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import scout.materiel.Fixtures;
import scout.materiel.accounts.User;
import scout.materiel.common.ApiError;
import scout.materiel.inventory.InventoryService;
import scout.materiel.inventory.Item;

/** Demandes datées : réservation à l'envoi, disponibilité par période, décisions de l'admin. */
class LoanServiceTest {
    Fixtures f;
    LoanService loans;
    InventoryService inventory;
    User admin;
    User guest;
    User other;
    long cuisine;
    long economes;

    @BeforeEach
    void setUp() {
        f = new Fixtures();
        loans = f.services.loans;
        inventory = f.services.inventory;
        admin = f.admin();
        guest = f.guest();
        other = f.user("autre", false);
        cuisine = f.category("Cuisine", null, false);
        economes = f.item("Économes", cuisine, 5);
    }

    static String day(int fromToday) {
        return LocalDate.now().plusDays(fromToday).toString();
    }

    /** Demande en préparation de user, du jour J+from au jour J+to. */
    void draft(User user, int from, int to) {
        LoanService.Draft form = new LoanService.Draft();
        form.name = "Camp " + user.username;
        form.startDate = day(from);
        form.endDate = day(to);
        loans.saveDraft(user, form);
    }

    /** user réserve qty économes du jour J+from au jour J+to. */
    long reserve(User user, int qty, int from, int to) {
        return reserve(user, economes, qty, from, to);
    }

    long reserve(User user, long item, int qty, int from, int to) {
        draft(user, from, to);
        loans.addToCart(user, item, qty);
        return loans.submitCart(user);
    }

    Item seenBy(User user, long itemId) {
        return inventory.itemPage(user, itemId, Map.of()).item;
    }

    // Demande en préparation ------------------------------------------------------------------

    @Test
    void cartNeedsARequestWithNameAndDatesFirst() {
        ApiError error = assertThrows(ApiError.class, () -> loans.addToCart(guest, economes, 1));
        assertTrue(error.messages.get(0).contains("Créez d'abord votre demande"));
        assertEquals(0, loans.cartCount(guest.id));
        // Sans demande, l'invité voit tout le matériel
        assertEquals(5, seenBy(guest, economes).available);

        draft(guest, 3, 5);
        assertEquals(1, loans.addToCart(guest, economes, 1).cartCount);
        LoanService.Draft draft = loans.cart(guest).draft;
        assertEquals("Camp invite", draft.name);
        assertEquals(day(3), draft.startDate);
    }

    @Test
    void draftIsValidated() {
        LoanService.Draft form = new LoanService.Draft();
        form.startDate = day(-1);
        form.endDate = day(-3);
        ApiError error = assertThrows(ApiError.class, () -> loans.saveDraft(guest, form));
        assertEquals(List.of(
                "Donnez un nom à votre demande (par exemple « Camp d'été louveteaux »).",
                "La date de début ne peut pas être passée.",
                "La date de fin doit être après la date de début."), error.messages);
        form.name = "WE";
        form.startDate = "";
        form.endDate = "pas une date";
        assertEquals(List.of("Indiquez la date de début.", "Indiquez la date de fin."),
                assertThrows(ApiError.class, () -> loans.saveDraft(guest, form)).messages);
        assertTrue(loans.draft(guest.id).isEmpty());
    }

    @Test
    void abandoningTheRequestEmptiesTheCart() {
        draft(guest, 1, 2);
        loans.addToCart(guest, economes, 2);
        loans.abandonDraft(guest);
        assertEquals(0, loans.cartCount(guest.id));
        assertTrue(loans.draft(guest.id).isEmpty());
    }

    // Envoi : réservation immédiate pour les dates -----------------------------------------------

    @Test
    void submittingReservesTheItemsForTheRequestDates() {
        long id = reserve(guest, 2, 10, 15);
        LoanRequest request = loans.findRequest(id).orElseThrow();
        assertEquals("Camp invite", request.name);
        assertEquals(day(10), request.startDate);
        assertEquals(day(15), request.endDate);
        assertEquals("a_valider", request.getStatus(), "réservée, en attente de la validation de l'admin");
        assertEquals(LineStatus.RESERVED, request.lines.get(0).status);
        assertEquals(0, loans.cartCount(guest.id), "panier vidé");
        assertTrue(loans.draft(guest.id).isEmpty(), "il faut créer une nouvelle demande pour la suite");
    }

    @Test
    void reservationsOnlyBlockOverlappingDates() {
        reserve(guest, 5, 10, 15);
        // Chevauche (même un seul jour) : invisible pour un autre invité
        draft(other, 15, 20);
        assertEquals(404, assertThrows(ApiError.class, () -> seenBy(other, economes)).status);
        assertTrue(inventory.listPage(other, cuisine, null, Map.of()).groups.isEmpty());
        assertTrue(inventory.listPage(other, null, null, Map.of()).families.isEmpty(), "famille vide masquée");
        assertThrows(ApiError.class, () -> loans.addToCart(other, economes, 1));
        // Juste après : tout est libre
        draft(other, 16, 20);
        assertEquals(5, seenBy(other, economes).available);
        // Juste avant aussi
        draft(other, 1, 9);
        assertEquals(5, seenBy(other, economes).available);
    }

    @Test
    void partialReservationLeavesTheRestForTheSameDates() {
        reserve(guest, 2, 10, 15);
        draft(other, 12, 12);
        assertEquals(3, seenBy(other, economes).available);
        LoanService.CartChange change = loans.addToCart(other, economes, 10);
        assertTrue(change.limited);
        assertEquals(3, loans.cart(other).items.get(0).inCart);
    }

    @Test
    void availabilityIsCheckedAgainAtSubmit() {
        draft(guest, 10, 12);
        loans.addToCart(guest, economes, 4);
        reserve(other, 3, 11, 11);
        ApiError error = assertThrows(ApiError.class, () -> loans.submitCart(guest));
        assertEquals(List.of("Économes : il n'en reste que 2 disponibles à ces dates."), error.messages);
        assertEquals(1, loans.cartCount(guest.id), "le panier est conservé");
    }

    @Test
    void changingTheDatesTrimsTheCart() {
        reserve(other, 4, 10, 10);
        draft(guest, 20, 21);
        loans.addToCart(guest, economes, 5);
        draft(guest, 9, 11);
        LoanService.CartView cart = loans.cart(guest);
        assertTrue(cart.removed);
        assertEquals(1, cart.items.get(0).inCart);
    }

    @Test
    void oldRequestsWithoutDatesNoLongerBlock() {
        String now = Instant.now().toString();
        f.services.db.tx(tx -> {
            long id = tx.insert("INSERT INTO requests (requester_id, created_at, updated_at) VALUES (?, ?, ?)", other.id, now, now);
            return tx.insert("INSERT INTO request_lines (request_id, item_id, quantity, status) VALUES (?, ?, 5, 'reservee')", id, economes);
        });
        draft(guest, 1, 1);
        assertEquals(5, seenBy(guest, economes).available);
        assertEquals(5, seenBy(admin, economes).available);
    }

    @Test
    void adminSeesWhatIsOutToday() {
        reserve(guest, 2, 0, 3);
        reserve(other, 1, 5, 6);
        Item item = seenBy(admin, economes);
        assertEquals(2, item.reserved);
        assertEquals(3, item.available);
        assertEquals(2, inventory.itemPage(admin, economes, Map.of()).reservedLines.size(), "réservations en cours et à venir");
        assertNull(seenBy(guest, economes).pending, "les invités ne voient pas les demandes en attente");
    }

    @Test
    void consumablesAreVisibleButNotReservable() {
        long food = f.category("Alimentation", null, true);
        long sugar = f.item("Sucre", f.category("Épicerie", food, false), 10);
        draft(guest, 1, 2);
        Item item = seenBy(guest, sugar);
        assertFalse(item.reservable);
        assertEquals(0, item.addable);
        assertThrows(ApiError.class, () -> loans.addToCart(guest, sugar, 1));
    }

    // Décisions de l'admin ------------------------------------------------------------------

    @Test
    void unreservedLineCanOnlyBeReservedAgainIfStillFreeOnItsDates() {
        long tent = f.item("Tente", cuisine, 1);
        long id = reserve(guest, tent, 1, 10, 15);
        long line = loans.findRequest(id).orElseThrow().lines.get(0).id;
        loans.applyDecisions(id, null, List.of(new LoanService.Decision(line, LoanService.UNRESERVE, null, "plus tard")));
        LoanRequest.Line updated = loans.findRequest(id).orElseThrow().lines.get(0);
        assertEquals(LineStatus.PENDING, updated.status);
        assertEquals("plus tard", updated.adminComment);

        // Entre-temps, la tente part pour des dates qui chevauchent
        reserve(other, tent, 1, 14, 16);
        ApiError error = assertThrows(ApiError.class, () -> loans.applyDecisions(id, LoanService.RESERVE_ALL, null));
        assertEquals(List.of("Tente : seulement 0 disponible."), error.messages);
        assertEquals(LineStatus.PENDING, loans.findRequest(id).orElseThrow().lines.get(0).status, "tout-ou-rien");
    }

    @Test
    void actionMustMatchCurrentStatus() {
        long id = reserve(guest, 1, 1, 1);
        long line = loans.findRequest(id).orElseThrow().lines.get(0).id;
        ApiError error = assertThrows(ApiError.class, () -> loans.applyDecisions(id, null,
                List.of(new LoanService.Decision(line, LoanService.REFUSE, null, null))));
        assertTrue(error.messages.get(0).contains("action impossible"));
    }

    @Test
    void returnedItemsAreFreeAgain() {
        long id = reserve(guest, 5, 10, 15);
        loans.applyDecisions(id, LoanService.RETURN_ALL, null);
        assertEquals("terminee", loans.findRequest(id).orElseThrow().getStatus());
        draft(other, 10, 15);
        assertEquals(5, seenBy(other, economes).available);
    }

    // Invité --------------------------------------------------------------------------------

    @Test
    void guestCancelsReservedLinesOfOwnRequest() {
        long id = reserve(guest, 5, 10, 15);
        assertThrows(ApiError.class, () -> loans.cancelRequest(id, other));
        assertEquals(1, loans.cancelRequest(id, guest).size());
        assertEquals("annulee", loans.findRequest(id).orElseThrow().getStatus());
        assertThrows(ApiError.class, () -> loans.cancelRequest(id, guest), "plus rien à annuler");
        draft(other, 10, 15);
        assertEquals(5, seenBy(other, economes).available, "les articles sont libérés");
    }

    @Test
    void manageTabs() {
        long reserved = reserve(guest, 1, 1, 1);
        long unreserved = reserve(other, 1, 2, 2);
        assertEquals(List.of(unreserved, reserved), ids(loans.manageList("a-traiter")), "demandes envoyées : à valider");
        assertEquals(2, loans.pendingRequestCount());

        loans.applyDecisions(reserved, LoanService.VALIDATE, null);
        loans.applyDecisions(unreserved, LoanService.VALIDATE, null);
        loans.applyDecisions(unreserved, null, List.of(new LoanService.Decision(
                loans.findRequest(unreserved).orElseThrow().lines.get(0).id, LoanService.UNRESERVE, null, null)));
        assertEquals(List.of(unreserved), ids(loans.manageList("a-traiter")));
        assertEquals(List.of(reserved), ids(loans.manageList("en-cours")));
        assertEquals(2, loans.manageList("toutes").size());
        assertEquals(1, loans.pendingRequestCount());
    }

    @Test
    void adminValidatesASubmittedRequest() {
        long id = reserve(guest, 2, 10, 12);
        assertEquals(1, loans.applyDecisions(id, LoanService.VALIDATE, null));
        LoanRequest request = loans.findRequest(id).orElseThrow();
        assertEquals("reservee", request.getStatus());
        assertEquals(LineStatus.RESERVED, request.lines.get(0).status);
        assertTrue(loans.manageList("a-traiter").isEmpty());
        assertThrows(ApiError.class, () -> loans.applyDecisions(id, LoanService.VALIDATE, null), "déjà validée");
    }

    @Test
    void adminCancelsASubmittedRequestAndFreesTheItems() {
        long id = reserve(guest, 5, 10, 12);
        assertEquals(1, loans.applyDecisions(id, LoanService.REFUSE_ALL, null));
        LoanRequest request = loans.findRequest(id).orElseThrow();
        assertEquals(LineStatus.REFUSED, request.lines.get(0).status);
        assertEquals("terminee", request.getStatus());
        assertTrue(loans.manageList("a-traiter").isEmpty());
        draft(other, 10, 12);
        assertEquals(5, seenBy(other, economes).available, "articles libérés");
        assertThrows(ApiError.class, () -> loans.applyDecisions(id, LoanService.REFUSE_ALL, null), "plus rien à annuler");
    }

    @Test
    void guestCannotSeeSomeoneElsesRequest() {
        long id = reserve(guest, 1, 1, 1);
        assertEquals(404, assertThrows(ApiError.class, () -> loans.requestFor(other, id, false)).status);
        assertEquals(403, assertThrows(ApiError.class, () -> loans.requestFor(guest, id, true)).status);
    }

    // E-mails -------------------------------------------------------------------------------

    @Test
    void notificationsGoToAdminAndGuest() {
        long id = reserve(guest, 2, 10, 12);
        assertTrue(f.services.notifications.newRequest(loans.findRequest(id).orElseThrow()));
        assertEquals(2, f.services.mailer.outbox.size());
        assertEquals(List.of("chef@example.org"), f.services.mailer.outbox.get(0).to);
        assertTrue(f.services.mailer.outbox.get(0).body.contains("http://test.local/gestion/demandes/" + id));
        assertEquals(List.of("invite@example.org"), f.services.mailer.outbox.get(1).to);
        String guestMail = f.services.mailer.outbox.get(1).body;
        assertTrue(guestMail.contains("« Camp invite »"), guestMail);
        assertTrue(guestMail.contains(Period.of(day(10), day(12)).label()), guestMail);
    }

    @Test
    void extraInformationGoesAtTheEndOfTheAdminMailOnly() {
        draft(guest, 3, 4);
        loans.addToCart(guest, economes, 1);
        long id = loans.submitCart(guest, "  Retrait vendredi 18 h, merci !  ");
        LoanRequest request = loans.findRequest(id).orElseThrow();
        assertEquals("Retrait vendredi 18 h, merci !", request.message);
        f.services.notifications.newRequest(request);
        String adminMail = f.services.mailer.outbox.get(0).body;
        assertTrue(adminMail.contains("Informations complémentaires de "), adminMail);
        assertTrue(adminMail.indexOf("Retrait vendredi 18 h") > adminMail.indexOf("/gestion/demandes/" + id), "en fin de mail");
        assertFalse(f.services.mailer.outbox.get(1).body.contains("Retrait vendredi"), "pas dans la confirmation de l'invité");

        long withoutMessage = reserve(other, 1, 3, 4);
        f.services.notifications.newRequest(loans.findRequest(withoutMessage).orElseThrow());
        assertFalse(f.services.mailer.outbox.get(2).body.contains("Informations complémentaires"));
    }

    @Test
    void notificationRecipientsSetInManagementWinOverDefaults() {
        assertEquals(List.of("chef@example.org"), f.services.notifications.adminRecipients(), "par défaut : les comptes admin");
        f.services.notifications.saveRecipients(" materiel@scouts.fr, Tresorier@scouts.fr ;tresorier@SCOUTS.fr,");
        assertEquals(List.of("materiel@scouts.fr", "Tresorier@scouts.fr"), f.services.notifications.adminRecipients());

        long id = reserve(guest, 1, 1, 1);
        f.services.notifications.newRequest(loans.findRequest(id).orElseThrow());
        assertEquals(List.of("materiel@scouts.fr", "Tresorier@scouts.fr"), f.services.mailer.outbox.get(0).to);

        ApiError error = assertThrows(ApiError.class, () -> f.services.notifications.saveRecipients("ok@scouts.fr, pas-une-adresse"));
        assertEquals("Adresse e-mail invalide : pas-une-adresse", error.messages.get(0));
        assertEquals(2, f.services.notifications.adminRecipients().size(), "rien enregistré en cas d'erreur");

        f.services.notifications.saveRecipients("");
        assertEquals(List.of("chef@example.org"), f.services.notifications.adminRecipients(), "vide : retour au défaut");
    }

    @Test
    void envRecipientsUsedWhenNothingSetInManagement() {
        Fixtures withEnv = new Fixtures(Map.of("ADMIN_EMAILS", "env@scouts.fr"));
        assertEquals(List.of("env@scouts.fr"), withEnv.services.notifications.adminRecipients());
        assertEquals("env", withEnv.services.notifications.recipientsSettings().get("source"));
        withEnv.services.notifications.saveRecipients("ecran@scouts.fr");
        assertEquals(List.of("ecran@scouts.fr"), withEnv.services.notifications.adminRecipients());
    }

    private static List<Long> ids(List<LoanRequest> requests) {
        return requests.stream().map(r -> r.id).collect(java.util.stream.Collectors.toList());
    }
}
