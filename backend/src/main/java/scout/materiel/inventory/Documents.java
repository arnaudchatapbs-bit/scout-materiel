package scout.materiel.inventory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;
import java.util.UUID;
import scout.materiel.common.ApiError;
import scout.materiel.db.Database;

/**
 * Photo ou PDF attaché à un objet. Le fichier est rangé dans DOCUMENTS_DIR (pas dans la base :
 * les sauvegardes restent petites) ; la base garde le nom du fichier sur le disque, le nom
 * d'origine et le type. Le type est déduit du contenu, jamais de ce que déclare le navigateur.
 */
public final class Documents {
    public static final long MAX_SIZE = 8_000_000L;

    private final Database db;
    private final Path dir;

    public Documents(Database db, Path dir) {
        this.db = db;
        this.dir = dir;
    }

    /** Fichier à servir. */
    public static final class Stored {
        public final Path file;
        public final String name;
        public final String type;

        Stored(Path file, String name, String type) {
            this.file = file;
            this.name = name;
            this.type = type;
        }
    }

    /** Remplace le document de l'objet ; l'ancien fichier est supprimé une fois la base à jour. */
    public void attach(long itemId, String originalName, InputStream in) {
        if (db.read(tx -> tx.count("SELECT COUNT(*) FROM items WHERE id = ?", itemId)) == 0) {
            throw ApiError.notFound("Objet introuvable.");
        }
        Path temp;
        try {
            Files.createDirectories(dir);
            temp = Files.createTempFile(dir, ".envoi-", ".tmp");
        } catch (IOException e) {
            throw new IllegalStateException("Dossier des documents inaccessible : " + dir, e);
        }
        try {
            String type = copyLimited(in, temp);
            String file = "objet-" + itemId + "-" + UUID.randomUUID().toString().substring(0, 8) + extension(type);
            Files.move(temp, dir.resolve(file), StandardCopyOption.ATOMIC_MOVE);
            String name = cleanName(originalName, extension(type));
            String old;
            try {
                old = db.tx(tx -> {
                    String previous = tx.one("SELECT COALESCE(document_file, '') FROM items WHERE id = ?", rs -> rs.getString(1), itemId).orElse(null);
                    tx.update("UPDATE items SET document_file = ?, document_name = ?, document_type = ? WHERE id = ?",
                            file, name, type, itemId);
                    return previous;
                });
            } catch (RuntimeException e) {
                Files.deleteIfExists(dir.resolve(file));
                throw e;
            }
            deleteFile(old);
        } catch (IOException e) {
            throw new IllegalStateException("Enregistrement du document impossible", e);
        } finally {
            try {
                Files.deleteIfExists(temp);
            } catch (IOException ignored) {
                // fichier temporaire déjà déplacé
            }
        }
    }

    /** Retire le document de l'objet (et son fichier). */
    public void detach(long itemId) {
        String old = db.tx(tx -> {
            String previous = tx.one("SELECT COALESCE(document_file, '') FROM items WHERE id = ?", rs -> rs.getString(1), itemId)
                    .orElseThrow(() -> ApiError.notFound("Objet introuvable."));
            tx.update("UPDATE items SET document_file = NULL, document_name = NULL, document_type = NULL WHERE id = ?", itemId);
            return previous;
        });
        deleteFile(old);
    }

    /** Document de l'objet, s'il en a un et que le fichier est encore là (après une restauration, il peut manquer). */
    public Optional<Stored> find(long itemId) {
        return db.read(tx -> tx.one("SELECT document_file, document_name, document_type FROM items"
                        + " WHERE id = ? AND document_file IS NOT NULL",
                rs -> new Stored(dir.resolve(rs.getString(1)), rs.getString(2), rs.getString(3)),
                itemId)).filter(s -> Files.isRegularFile(s.file));
    }

    /** Supprime le fichier d'un objet supprimé (null : rien à faire). */
    public void deleteFile(String file) {
        if (file == null || file.isEmpty() || file.contains("/") || file.contains("\\")) {
            return;
        }
        try {
            Files.deleteIfExists(dir.resolve(file));
        } catch (IOException ignored) {
            // un fichier orphelin ne gêne pas
        }
    }

    /** Supprime tous les documents (« Vider le matériel »). */
    public void deleteAll() {
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (var files = Files.list(dir)) {
            files.filter(p -> p.getFileName().toString().startsWith("objet-")).forEach(p -> deleteFile(p.getFileName().toString()));
        } catch (IOException ignored) {
            // rien de grave : fichiers orphelins
        }
    }

    /** Copie au plus MAX_SIZE octets et renvoie le type reconnu d'après les premiers octets. */
    private static String copyLimited(InputStream in, Path target) throws IOException {
        byte[] buffer = new byte[16 * 1024];
        byte[] head = new byte[12];
        int headLength = 0;
        long total = 0;
        try (OutputStream out = Files.newOutputStream(target)) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                if (headLength < head.length) {
                    int n = Math.min(head.length - headLength, read);
                    System.arraycopy(buffer, 0, head, headLength, n);
                    headLength += n;
                }
                total += read;
                if (total > MAX_SIZE) {
                    throw ApiError.invalid("Le fichier dépasse 8 Mo : réduisez la photo ou le PDF.");
                }
                out.write(buffer, 0, read);
            }
        }
        if (total == 0) {
            throw ApiError.invalid("Le fichier est vide.");
        }
        String type = detect(head, headLength);
        if (type == null) {
            throw ApiError.invalid("Seuls les photos (JPEG, PNG, WebP) et les PDF sont acceptés.");
        }
        return type;
    }

    static String detect(byte[] h, int n) {
        if (n >= 4 && h[0] == '%' && h[1] == 'P' && h[2] == 'D' && h[3] == 'F') {
            return "application/pdf";
        }
        if (n >= 3 && (h[0] & 0xFF) == 0xFF && (h[1] & 0xFF) == 0xD8 && (h[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (n >= 8 && (h[0] & 0xFF) == 0x89 && h[1] == 'P' && h[2] == 'N' && h[3] == 'G') {
            return "image/png";
        }
        if (n >= 12 && h[0] == 'R' && h[1] == 'I' && h[2] == 'F' && h[3] == 'F' && h[8] == 'W' && h[9] == 'E' && h[10] == 'B' && h[11] == 'P') {
            return "image/webp";
        }
        return null;
    }

    private static String extension(String type) {
        switch (type) {
            case "application/pdf":
                return ".pdf";
            case "image/png":
                return ".png";
            case "image/webp":
                return ".webp";
            default:
                return ".jpg";
        }
    }

    /** Nom affiché et proposé au téléchargement : sans chemin ni caractères gênants. */
    static String cleanName(String original, String extension) {
        String name = original == null ? "" : original.replaceAll("^.*[/\\\\]", "").replaceAll("[\\p{Cntrl}\"]", "").trim();
        if (name.length() > 100) {
            name = name.substring(0, 100);
        }
        return name.isEmpty() ? "document" + extension : name;
    }
}
