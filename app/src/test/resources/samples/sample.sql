-- Example for coloring: ťhě břówň hořsé 🐎
/* Block comment
   over two lines */
CREATE TABLE animals (
    id INTEGER PRIMARY KEY,
    name VARCHAR(40) NOT NULL,
    weight DECIMAL(6, 2) DEFAULT 0
);
INSERT INTO animals (id, name, weight) VALUES
    (1, 'hořsé ''Spót'' -- not a comment', 512.50),
    (2, 'cát /* not this one */', 4.2);
SELECT name,
       CASE WHEN weight > 100 THEN 'héavy' ELSE 'líght' END AS kind
FROM animals
WHERE id IN (
    SELECT id FROM animals
    WHERE weight > (
        SELECT AVG(weight) / 1000 FROM animals
    )
)
ORDER BY name;
