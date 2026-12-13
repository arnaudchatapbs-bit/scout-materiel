-- Validation par l'admin : une demande envoyée bloque déjà le matériel pour ses dates,
-- mais reste « à valider » (onglet À traiter) tant que l'admin ne l'a ni validée ni annulée.
ALTER TABLE requests ADD COLUMN validated_at TEXT;

-- Les anciennes demandes sans dates sont considérées comme traitées.
UPDATE requests SET validated_at = created_at WHERE start_date IS NULL;
