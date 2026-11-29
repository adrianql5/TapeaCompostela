package gal.usc.etse.es.tapeacompostela.repository;

import gal.usc.etse.es.tapeacompostela.model.entity.Tag;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
public interface TagRepository extends JpaRepository<Tag, Long> {
    // Consultas derivadas. Spring escribe el SQL a partir del nombre del método
    Optional<Tag> findByName(String name);
    // El primero por id: si dos requests crearon a la vez "Tapas" y "tapas" hay dos filas, y siempre se usa la misma
    Optional<Tag> findFirstByNameIgnoreCaseOrderByIdAsc(String name);
    // Crea el tag si no existe. Si otra request lo creó a la vez no falla ni deja la transacción en rollback-only:
    // después se busca con findFirstByNameIgnoreCaseOrderByIdAsc. Con IDENTITY, save() no sirve aquí porque lanza la excepción
    @Modifying
    @Query(value = "INSERT INTO tags (name) VALUES (:name) ON CONFLICT (name) DO NOTHING", nativeQuery = true)
    void insertIfAbsent(@Param("name") String name);

    boolean existsByName(String name);
}