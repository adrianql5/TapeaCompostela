package gal.usc.etse.es.tapeacompostela.repository;

import gal.usc.etse.es.tapeacompostela.model.entity.User;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {
    // Los roles siempre se necesitan con el usuario (login, token), por lo que deben ir en la misma query
    @EntityGraph(attributePaths = {"roles"})
    Optional<User> findByUsername(String username);

    // El usuario con su fila bloqueada (SELECT ... FOR UPDATE) hasta el final de la transacción
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM User u WHERE u.id = :id")
    Optional<User> findByIdForUpdate(@Param("id") Long id);

    boolean existsByUsername(String username);
    boolean existsByEmail(String email);
}