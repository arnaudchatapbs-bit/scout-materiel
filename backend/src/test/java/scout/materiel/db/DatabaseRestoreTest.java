package scout.materiel.db;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.sql.Statement;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Restauration à chaud sur une vraie base fichier en WAL (comme sur le Pi). */
class DatabaseRestoreTest {
    @TempDir
    Path dir;

    @Test
    void restoreReplacesTheContentOfALiveWalDatabase() {
        Path copy = dir.resolve("copie.sqlite3");
        try (Database db = Database.open(dir.resolve("db.sqlite3").toString())) {
            db.tx(tx -> tx.insert("INSERT INTO categories (name) VALUES ('Avant')"));
            db.withConnection(c -> {
                try (Statement st = c.createStatement()) {
                    st.execute("VACUUM INTO '" + copy + "'");
                }
                return null;
            });
            db.tx(tx -> tx.insert("INSERT INTO categories (name) VALUES ('Après')"));
            assertEquals(2L, (long) db.read(tx -> tx.count("SELECT COUNT(*) FROM categories")));

            db.restoreFrom(copy);
            assertEquals(1L, (long) db.read(tx -> tx.count("SELECT COUNT(*) FROM categories")));
            // La connexion reste utilisable, en WAL, avec les clés étrangères
            db.tx(tx -> tx.insert("INSERT INTO categories (name) VALUES ('Encore')"));
            assertEquals("wal", db.read(tx -> tx.one("PRAGMA journal_mode", rs -> rs.getString(1)).orElseThrow()));
            assertEquals(1L, (long) db.read(tx -> tx.count("PRAGMA foreign_keys")));
        }
    }
}
