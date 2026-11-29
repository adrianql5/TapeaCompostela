package gal.usc.etse.es.tapeacompostela.repository;

import gal.usc.etse.es.tapeacompostela.model.entity.Business;

import org.springframework.data.domain.Example;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface BusinessRepository extends JpaRepository<Business, Long> {
    // Los negocios que tienen el tag con ese id (consulta derivada sobre Business.tags.id)
    List<Business> findAllByTagsId(Long tagId);

    // ¿Hay otro negocio con ese nombre (sin distinguir mayúsculas) dentro de un rectángulo de coordenadas?
    // excludedId es el propio negocio al editarlo (-1 al crear: ningún id lo es)
    @Query("SELECT COUNT(b) > 0 FROM Business b WHERE LOWER(b.name) = LOWER(:name) AND b.id <> :excludedId " +
            "AND b.latitude BETWEEN :minLat AND :maxLat AND b.longitude BETWEEN :minLon AND :maxLon")
    boolean existsNearWithName(@Param("name") String name, @Param("excludedId") Long excludedId,
                               @Param("minLat") double minLat, @Param("maxLat") double maxLat,
                               @Param("minLon") double minLon, @Param("maxLon") double maxLon);

    // Los mismos métodos que JpaRepository, pero cargando las relaciones en la misma query en vez de una más
    // por negocio. La búsqueda solo hace el join con el owner: un join con una colección (tags) obligaría
    // a Hibernate a paginar en memoria
    @Override
    @EntityGraph(attributePaths = {"owner"})
    <S extends Business> Page<S> findAll(Example<S> example, Pageable pageable);

    @Override
    @EntityGraph(attributePaths = {"owner", "tags"})
    Optional<Business> findById(Long id);
}