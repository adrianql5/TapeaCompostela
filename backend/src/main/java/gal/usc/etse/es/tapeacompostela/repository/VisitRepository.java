package gal.usc.etse.es.tapeacompostela.repository;

import gal.usc.etse.es.tapeacompostela.model.entity.Visit;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;

public interface VisitRepository extends JpaRepository<Visit, Long> {
    // ¿Ya hubo una visita de este cliente a este local desde ese momento? Lo usa BusinessService.addVisit
    boolean existsByUserIdAndBusinessIdAndCreatedAtAfter(Long userId, Long businessId, LocalDateTime moment);
}
