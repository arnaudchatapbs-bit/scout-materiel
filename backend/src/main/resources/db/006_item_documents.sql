-- Photo ou PDF d'un objet : le fichier est sur le disque (DOCUMENTS_DIR), hors de la base,
-- donc hors des sauvegardes ; la base ne garde que son nom et son type.
ALTER TABLE items ADD COLUMN document_file TEXT;
ALTER TABLE items ADD COLUMN document_name TEXT;
ALTER TABLE items ADD COLUMN document_type TEXT;
