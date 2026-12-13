package scout.materiel.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.javalin.Javalin;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.dhatim.fastexcel.reader.ReadableWorkbook;
import org.dhatim.fastexcel.reader.Row;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import scout.materiel.Fixtures;
import scout.materiel.accounts.User;
import scout.materiel.inventory.NomenclatureImporter;

/** Sauvegarde, restauration, export Excel, vidage du matériel et suppression d'une demande. */
class DataRoutesTest {
    @TempDir
    Path backups;
    Fixtures f;
    Javalin app;
    HttpClient http = HttpClient.newHttpClient();
    String base;
    User guest;
    long tent;
    long stove;

    @BeforeEach
    void setUp() {
        f = new Fixtures(Map.of("BACKUP_DIR", backups.toString()));
        f.admin();
        guest = f.guest();
        long camping = f.category("Camping", null, false);
        long tents = f.category("Tentes", camping, false);
        tent = f.item("Tente 4 places", tents, 3);
        stove = f.item("Réchaud", camping, 2);
        app = WebApp.create(f.services).start("127.0.0.1", 0);
        base = "http://127.0.0.1:" + app.port();
    }

    @AfterEach
    void tearDown() {
        app.stop();
    }

    HttpRequest.Builder request(String path, String cookie) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(base + path)).header("X-Requested-With", "test");
        if (cookie != null) {
            request.header("Cookie", cookie);
        }
        return request;
    }

    String login(String username) throws Exception {
        HttpResponse<String> response = http.send(request("/api/auth/connexion", null)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"login\":\"" + username + "\",\"password\":\"" + Fixtures.PASSWORD + "\"}"))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), response.body());
        return response.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
    }

    HttpResponse<byte[]> get(String path, String cookie) throws Exception {
        return http.send(request(path, cookie).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    HttpResponse<String> send(String method, String path, String cookie) throws Exception {
        return http.send(request(path, cookie).method(method, HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    HttpResponse<String> upload(String path, String cookie, String filename, byte[] content) throws Exception {
        String boundary = "----limite" + System.nanoTime();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"fichier\"; filename=\"" + filename
                + "\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(content);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return http.send(request(path, cookie).header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).build(), HttpResponse.BodyHandlers.ofString());
    }

    long count(String table) {
        return f.services.db.read(tx -> tx.count("SELECT COUNT(*) FROM " + table));
    }

    /** Demande en préparation de l'invité (nom + dates), nécessaire avant d'ajouter au panier. */
    void draft() {
        if (f.services.loans.draft(guest.id).isEmpty()) {
            scout.materiel.loans.LoanService.Draft form = new scout.materiel.loans.LoanService.Draft();
            form.name = "Week-end";
            form.startDate = java.time.LocalDate.now().plusDays(7).toString();
            form.endDate = java.time.LocalDate.now().plusDays(8).toString();
            f.services.loans.saveDraft(guest, form);
        }
    }

    long submitRequest() {
        draft();
        f.services.loans.addToCart(guest, tent, 2);
        return f.services.loans.submitCart(guest);
    }

    @Test
    void guestsCannotUseDataRoutes() throws Exception {
        String cookie = login("invite");
        assertEquals(403, get("/api/gestion/sauvegarde", cookie).statusCode());
        assertEquals(403, get("/api/gestion/export", cookie).statusCode());
        assertEquals(403, send("POST", "/api/gestion/materiel/vider", cookie).statusCode());
        assertEquals(403, upload("/api/gestion/restauration", cookie, "x.gz", new byte[]{1}).statusCode());
        long id = submitRequest();
        assertEquals(403, send("DELETE", "/api/gestion/demandes/" + id, cookie).statusCode());
        assertEquals(2, count("items"));
        assertEquals(1, count("requests"));
    }

    @Test
    void backupCanBeDownloadedThenRestored() throws Exception {
        String admin = login("chef");
        HttpResponse<byte[]> backup = get("/api/gestion/sauvegarde", admin);
        assertEquals(200, backup.statusCode());
        assertTrue(backup.headers().firstValue("Content-Disposition").orElseThrow().contains(".sqlite3.gz"));

        // Changements après la sauvegarde, effacés par la restauration
        submitRequest();
        f.services.db.tx(tx -> tx.update("DELETE FROM items WHERE id = ?", stove));
        assertEquals(1, count("items"));

        HttpResponse<String> restored = upload("/api/gestion/restauration", admin, "sauvegarde.sqlite3.gz", backup.body());
        assertEquals(200, restored.statusCode(), restored.body());
        assertTrue(restored.body().contains("\"relogin\":false"));
        assertEquals(2, count("items"));
        assertEquals(0, count("requests"));
        // L'admin reste connecté grâce au nouveau cookie
        String cookie = restored.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
        assertEquals(200, get("/api/auth/moi", cookie).statusCode());
        // Sauvegarde de sécurité de l'ancienne base (en plus de celle téléchargée)
        try (var files = Files.list(backups)) {
            assertEquals(2, files.filter(p -> p.getFileName().toString().startsWith("db-")).count());
        }
    }

    @Test
    void restoreRefusesAnythingButABackup() throws Exception {
        String admin = login("chef");
        HttpResponse<String> response = upload("/api/gestion/restauration", admin, "photo.gz", "pas une base".getBytes(StandardCharsets.UTF_8));
        assertEquals(400, response.statusCode());
        assertTrue(response.body().contains("sauvegarde"));
        assertEquals(2, count("items"));
    }

    @Test
    void exportIsAReimportableNomenclature() throws Exception {
        String admin = login("chef");
        HttpResponse<byte[]> export = get("/api/gestion/export", admin);
        assertEquals(200, export.statusCode());
        List<List<String>> rows;
        try (ReadableWorkbook workbook = new ReadableWorkbook(new ByteArrayInputStream(export.body()));
             var stream = workbook.findSheet("Nomenclature").orElseThrow().openStream()) {
            rows = stream.map(r -> cells(r)).collect(Collectors.toList());
        }
        assertEquals(3, rows.size());
        assertEquals("Famille", rows.get(0).get(0));
        assertEquals(List.of("Camping", "", "", "", "Réchaud", "", "2"), rows.get(1).subList(0, 7));
        assertEquals(List.of("Camping", "Tentes", "", "", "Tente 4 places", "", "3"), rows.get(2).subList(0, 7));

        // Vidé puis réimporté : on retrouve le même matériel
        assertEquals(200, send("POST", "/api/gestion/materiel/vider", admin).statusCode());
        NomenclatureImporter.Report report = new NomenclatureImporter(f.services.db)
                .run(new ByteArrayInputStream(export.body()), "Nomenclature", false);
        assertEquals(2, report.created);
        assertEquals(2, report.categoriesCreated);
    }

    private static List<String> cells(Row row) {
        return row.stream().map(c -> c == null ? "" : c.getText() == null ? "" : c.getText().replaceAll("\\.0$", ""))
                .collect(Collectors.toList());
    }

    @Test
    void clearingRemovesItemsCategoriesAndRequestsButKeepsAccounts() throws Exception {
        submitRequest();
        String admin = login("chef");
        HttpResponse<String> response = send("POST", "/api/gestion/materiel/vider", admin);
        assertEquals(200, response.statusCode(), response.body());
        assertTrue(response.body().contains("\"items\":2"));
        assertEquals(0, count("items"));
        assertEquals(0, count("categories"));
        assertEquals(0, count("requests"));
        assertEquals(0, count("request_lines"));
        assertEquals(2, count("users"));
        try (var files = Files.list(backups)) {
            assertEquals(1, files.count());
        }
    }

    @Test
    void requestLinesCarryTheItemComment() {
        f.services.db.tx(tx -> tx.update("UPDATE items SET comment = 'H20 D15 5L' WHERE id = ?", tent));
        draft();
        f.services.loans.addToCart(guest, stove, 1);
        long id = submitRequest();
        Map<Long, String> details = f.services.loans.findRequest(id).orElseThrow().lines.stream()
                .collect(Collectors.toMap(l -> l.itemId, l -> l.itemComment));
        assertEquals("H20 D15 5L", details.get(tent));
        assertEquals("", details.get(stove));
    }

    @Test
    void guestsNeverSeeItemReferences() throws Exception {
        f.services.db.tx(tx -> tx.update("UPDATE items SET reference = 'CS1' WHERE id = ?", tent));
        long id = submitRequest();
        String guestCookie = login("invite");
        for (String path : List.of("/api/materiel?q=tente", "/api/materiel/" + tent, "/api/panier", "/api/demandes", "/api/demandes/" + id)) {
            String body = new String(get(path, guestCookie).body(), StandardCharsets.UTF_8);
            assertFalse(body.contains("CS1"), path + " : " + body);
        }
        // Pas de recherche par référence pour l'invité (sinon elle se devinerait)
        assertFalse(new String(get("/api/materiel?q=CS1", guestCookie).body(), StandardCharsets.UTF_8).contains("Tente"));
        // E-mails : la référence n'apparaît que dans celui de l'admin
        f.services.notifications.newRequest(f.services.loans.findRequest(id).orElseThrow());
        for (var mail : f.services.mailer.outbox) {
            assertEquals(!mail.to.contains("invite@example.org"), mail.body.contains("CS1"), mail.body);
        }
        String admin = login("chef");
        assertTrue(new String(get("/api/materiel/" + tent, admin).body(), StandardCharsets.UTF_8).contains("CS1"));
        assertTrue(new String(get("/api/gestion/demandes/" + id, admin).body(), StandardCharsets.UTF_8).contains("CS1"));
    }

    @Test
    void adminCanDeleteARequest() throws Exception {
        long id = submitRequest();
        f.setLineStatus(id, "reservee");
        String admin = login("chef");
        assertEquals(204, send("DELETE", "/api/gestion/demandes/" + id, admin).statusCode());
        assertEquals(0, count("requests"));
        assertEquals(0, count("request_lines"));
        assertEquals(404, send("DELETE", "/api/gestion/demandes/" + id, admin).statusCode());
        assertFalse(f.services.loans.findRequest(id).isPresent());
    }

    // Photos et PDF des objets ---------------------------------------------------------------

    static final byte[] PDF = "%PDF-1.4\nmarqueur-du-document-pdf\n%%EOF".getBytes(StandardCharsets.UTF_8);

    long documentFiles() throws Exception {
        try (var files = Files.list(Path.of(f.services.config.documentsDir))) {
            return files.filter(p -> p.getFileName().toString().startsWith("objet-")).count();
        }
    }

    @Test
    void adminAttachesAPdfThatGuestsCanOpen() throws Exception {
        String admin = login("chef");
        String visitor = login("invite");
        HttpResponse<String> uploaded = upload("/api/gestion/materiel/" + tent + "/document", admin, "Notice tente.pdf", PDF);
        assertEquals(200, uploaded.statusCode(), uploaded.body());
        assertTrue(uploaded.body().contains("\"document\":{\"name\":\"Notice tente.pdf\",\"type\":\"application/pdf\"}"), uploaded.body());

        // L'invité voit qu'il y a un document, et peut l'ouvrir
        assertTrue(new String(get("/api/materiel/" + tent, visitor).body(), StandardCharsets.UTF_8).contains("\"document\""));
        HttpResponse<byte[]> document = get("/api/materiel/" + tent + "/document", visitor);
        assertEquals(200, document.statusCode());
        assertEquals("application/pdf", document.headers().firstValue("Content-Type").orElse("").replaceAll(";.*", ""));
        assertTrue(document.headers().firstValue("Content-Disposition").orElse("").startsWith("inline;"));
        assertEquals(new String(PDF, StandardCharsets.UTF_8), new String(document.body(), StandardCharsets.UTF_8));
        assertEquals(404, get("/api/materiel/" + stove + "/document", visitor).statusCode(), "pas de document");

        // Le fichier n'est pas dans la base, donc pas dans la sauvegarde
        HttpResponse<byte[]> backup = get("/api/gestion/sauvegarde", admin);
        String database = new String(new java.util.zip.GZIPInputStream(new ByteArrayInputStream(backup.body())).readAllBytes(),
                StandardCharsets.ISO_8859_1);
        assertTrue(database.contains("Notice tente.pdf"), "le nom reste en base");
        assertFalse(database.contains("marqueur-du-document-pdf"), "pas le contenu");
    }

    @Test
    void onlyAdminsUploadAndOnlyPhotosOrPdf() throws Exception {
        String admin = login("chef");
        assertEquals(403, upload("/api/gestion/materiel/" + tent + "/document", login("invite"), "a.pdf", PDF).statusCode());
        HttpResponse<String> text = upload("/api/gestion/materiel/" + tent + "/document", admin, "page.html",
                "<html><script>alert(1)</script>".getBytes(StandardCharsets.UTF_8));
        assertEquals(400, text.statusCode());
        assertTrue(text.body().contains("Seuls les photos"), text.body());
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0};
        assertEquals(200, upload("/api/gestion/materiel/" + tent + "/document", admin, "photo.png", png).statusCode());
        assertEquals("image/png", get("/api/materiel/" + tent + "/document", admin).headers()
                .firstValue("Content-Type").orElse("").replaceAll(";.*", ""));
        assertEquals(0, Files.list(Path.of(f.services.config.documentsDir)).filter(p -> p.toString().endsWith(".tmp")).count(),
                "pas de fichier temporaire oublié");
    }

    @Test
    void replacingRemovingAndDeletingCleanUpTheFiles() throws Exception {
        String admin = login("chef");
        upload("/api/gestion/materiel/" + tent + "/document", admin, "v1.pdf", PDF);
        upload("/api/gestion/materiel/" + tent + "/document", admin, "v2.pdf", PDF);
        assertEquals(1, documentFiles(), "l'ancien fichier est supprimé");

        assertEquals(200, send("DELETE", "/api/gestion/materiel/" + tent + "/document", admin).statusCode());
        assertEquals(0, documentFiles());
        assertEquals(404, get("/api/materiel/" + tent + "/document", admin).statusCode());

        upload("/api/gestion/materiel/" + stove + "/document", admin, "rechaud.pdf", PDF);
        assertEquals(204, send("DELETE", "/api/gestion/materiel/" + stove, admin).statusCode());
        assertEquals(0, documentFiles(), "supprimé avec l'objet");

        upload("/api/gestion/materiel/" + tent + "/document", admin, "v3.pdf", PDF);
        f.services.inventory.clearAll();
        assertEquals(0, documentFiles(), "supprimé en vidant le matériel");
    }

    @Test
    void adminRequestListsAndPagesLoad() throws Exception {
        long id = submitRequest();
        String admin = login("chef");
        for (String path : List.of("/api/gestion/demandes?onglet=a-traiter", "/api/gestion/demandes?onglet=en-cours",
                "/api/gestion/demandes?onglet=toutes", "/api/gestion/demandes/" + id, "/api/auth/moi")) {
            HttpResponse<byte[]> response = get(path, admin);
            assertEquals(200, response.statusCode(), path + " : " + new String(response.body(), StandardCharsets.UTF_8));
        }
        String list = new String(get("/api/gestion/demandes?onglet=a-traiter", admin).body(), StandardCharsets.UTF_8);
        assertTrue(list.contains("\"status\":\"a_valider\""), list);
    }
}
