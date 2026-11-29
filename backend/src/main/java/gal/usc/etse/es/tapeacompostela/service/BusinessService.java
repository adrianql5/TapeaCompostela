package gal.usc.etse.es.tapeacompostela.service;

import gal.usc.etse.es.tapeacompostela.exception.ConflictException;
import gal.usc.etse.es.tapeacompostela.exception.NotFoundException;
import gal.usc.etse.es.tapeacompostela.model.dto.BusinessDTO;
import gal.usc.etse.es.tapeacompostela.model.dto.VisitDTO;
import gal.usc.etse.es.tapeacompostela.model.entity.Business;
import gal.usc.etse.es.tapeacompostela.model.entity.Tag;
import gal.usc.etse.es.tapeacompostela.model.entity.User;
import gal.usc.etse.es.tapeacompostela.repository.BusinessRepository;
import gal.usc.etse.es.tapeacompostela.repository.TagRepository;
import gal.usc.etse.es.tapeacompostela.model.entity.Visit;
import gal.usc.etse.es.tapeacompostela.repository.UserRepository;
import gal.usc.etse.es.tapeacompostela.repository.VisitRepository;
import com.github.fge.jsonpatch.JsonPatchException;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.data.domain.Example;
import org.springframework.data.domain.ExampleMatcher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PostAuthorize;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.ErrorResponseException;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
// Solo lectura por defecto (readOnly).
// Los métodos que escriben lo sobrescriben con su propio @Transactional
@Transactional(readOnly = true)
public class BusinessService {
    private final BusinessRepository businesses;
    private final TagRepository tags;
    private final PatchUtils patchUtils;
    private final UserRepository users;
    private final VisitRepository visits;
    private final QrService qrService;

    // Los campos que un PATCH puede cambiar
    private static final Set<String> EDITABLE = Set.of("name", "description", "address", "latitude", "longitude", "priceRange", "phone", "visitPoints", "tags");
    
    private static final ExampleMatcher SEARCH = ExampleMatcher.matching().withIgnorePaths("averageRating", "ratingCount", "visitPoints").withMatcher("name", match -> match.contains().ignoreCase());

    public Page<BusinessDTO> getBusinesses(String name, Business.PriceRange priceRange, String owner, Pageable page){
        
        // Query by example, la sonda solo tiene los campos que le llegaron, el resto los ignora
        // El nombre coincide si contiene el texto sin distinguir mayúsculas ("taberna" encuentra "A Taberna do Bispo")
        Business probe = new Business();
        probe.setName(name);
        probe.setPriceRange(priceRange);
        // Los campos con valor por defecto (averageRating = 0, ratingCount = 0, visitPoints = 15) no son null, así que
        // formarían parte del filtro: withIgnorePaths los deja fuera. Query by Example no usa las listas
        probe.setAverageRating(null);
        probe.setRatingCount(null);
        probe.setVisitPoints(null);
        // Una sonda anidada: el owner de la sonda solo tiene el username, así que filtra por owner.username
        if (owner != null) {
            User ownerProbe = new User();
            ownerProbe.setUsername(owner);
            ownerProbe.setPoints(null);
            probe.setOwner(ownerProbe);
        }
        return businesses.findAll(Example.of(probe, SEARCH), page).map(this::toDTO);
    }

    public BusinessDTO getBusiness(Long id) {
        return businesses.findById(id).map(this::toDTO).orElseThrow(() -> new NotFoundException("Business", id));
    }

    // Solo propietarios y admins pueden crear negocios. El propietario es el usuario que hace la request, nunca el del JSON
    // @CacheEvict: findTags puede crear tags, y la caché de GET /tags no los tendría
    @Transactional
    @CacheEvict(cacheNames = "tags", allEntries = true)
    @PreAuthorize("hasRole('OWNER') or hasRole('ADMIN')")
    public BusinessDTO createBusiness(BusinessDTO business, String username) {
        Business entity = new Business();
        checkNoDuplicate(business, -1L);
        copy(business, entity);
        entity.setOwner(users.findByUsername(username).orElseThrow(() -> new NotFoundException("User", username)));
        return toDTO(businesses.save(entity));
    }

    // PUT reemplaza el negocio entero, cada campo tiene el valor que se le pasa en el nuevo negocio
    // si falta algún dato se pone a null
    // @PostAuthorize comprueba el resultado: el negocio debe ser del usuario logueado (o ser admin)
    // Si no, 403, y la transacción deshace el cambio
    @Transactional
    @CacheEvict(cacheNames = "tags", allEntries = true)
    @PostAuthorize("returnObject.owner() == authentication.name or hasRole('ADMIN')")
    public BusinessDTO replaceBusiness(Long id, BusinessDTO business) {
        Business entity = businesses.findById(id).orElseThrow(() -> new NotFoundException("Business", id));
        checkNoDuplicate(business, id);
        copy(business, entity);
        // No guardo, la entidad fue cargada en esta transacción, así que Hibernate guarda los cambios en el commit
        return toDTO(entity);
    }


    // PATCH solo cambia lo que dicen las operaciones. El negocio se convierte a su DTO, se le aplica el patch
    // y el resultado se copia de vuelta a la entidad
    @Transactional
    @CacheEvict(cacheNames = "tags", allEntries = true)
    @PostAuthorize("returnObject.owner() == authentication.name or hasRole('ADMIN')")
    public BusinessDTO updateBusiness(Long id, List<Map<String, Object>> updates) throws JsonPatchException {
        Business entity = businesses.findById(id).orElseThrow(() -> new NotFoundException("Business", id));
        BusinessDTO patched = patchUtils.applyPatch(toDTO(entity), updates, EDITABLE);

        checkNoDuplicate(patched, id);
        copy(patched, entity);

        // saveAndFlush envía el UPDATE ahora, así que si el resultado es inválido, el error ocurre aquí
        return toDTO(businesses.saveAndFlush(entity));
    }

    // Devuelve el negocio borrado para que @PostAuthorize pueda comprobar su dueño
    @Transactional
    @PostAuthorize("returnObject.owner() == authentication.name or hasRole('ADMIN')")
    public BusinessDTO deleteBusiness(Long id) {
        Business entity = businesses.findById(id).orElseThrow(() -> new NotFoundException("Business", id));
        // Sus reseñas y recompensas se borran también
        businesses.delete(entity);
        return toDTO(entity);
    }



    // Una visita: el dueño escanea el QR personal del cliente y el cliente gana los puntos por visita del local.
    // Un cliente solo recibe puntos de un mismo local una vez por hora. Todo en una transacción: si algo falla, no se suma nada
    @Transactional
    public VisitDTO addVisit(Long id, String qr, String username) {
        Business business = businesses.findById(id).orElseThrow(() -> new NotFoundException("Business", id));
        // Solo el dueño de este local da sus puntos (si no, 403), como al validar un canje
        if (business.getOwner() == null || !business.getOwner().getUsername().equals(username)) {
            throw new AccessDeniedException("Business " + id + " is not yours");
        }
        Long customerId = qrService.userIdOf(qr);
        if (customerId == null) {
            throw new ErrorResponseException(HttpStatus.BAD_REQUEST,
                    ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "The QR is not valid or has expired"), null);
        }
        // La fila del cliente queda bloqueada hasta el commit: dos escaneos a la vez se ponen en cola, y el segundo
        // ya ve la visita del primero en la comprobación de abajo
        User customer = users.findByIdForUpdate(customerId).orElseThrow(() -> new NotFoundException("User", customerId));
        // El dueño también es USER y tiene su QR: no puede darse puntos a sí mismo
        if (customer.getUsername().equals(username)) {
            throw new ConflictException("You cannot give points to yourself");
        }
        if (visits.existsByUserIdAndBusinessIdAndCreatedAtAfter(customerId, id, LocalDateTime.now().minusHours(1))) {
            throw new ConflictException("Customer " + customer.getUsername() + " already got visit points here in the last hour");
        }
        visits.save(Visit.builder().user(customer).business(business).build());
        // La entidad se cargó en esta transacción: el cambio se guarda en el commit, sin save
        customer.setPoints(customer.getPoints() + business.getVisitPoints());
        return new VisitDTO(customer.getUsername(), business.getId(), business.getName(), business.getVisitPoints());
    }

    // Dos negocios con el mismo nombre (sin mayúsculas ni espacios sobrantes) a menos de unos 50 m son el mismo local.
    // Rectángulo en vez de distancia: 0,00045° de latitud son 50 m y 0,0006° de longitud también, en Santiago
    private void checkNoDuplicate(BusinessDTO business, Long ownId) {
        String name = business.name() == null ? "" : business.name().trim();
        if (business.latitude() == null || business.longitude() == null || name.isEmpty()) {
            return;   // los datos obligatorios los valida @Valid / Hibernate
        }
        if (businesses.existsNearWithName(name, ownId,
                business.latitude() - 0.00045, business.latitude() + 0.00045,
                business.longitude() - 0.0006, business.longitude() + 0.0006)) {
            throw new ConflictException("There is already a business called " + name + " at that location");
        }
    }

    // Solo los campos que el cliente puede cambiar. id, averageRating, ratingCount, owner y createdAt no.
    // visitPoints es opcional: si no viene (un PUT o un POST sin él), se queda como estaba (15 en un local nuevo)
    private void copy(BusinessDTO business, Business entity) {
        entity.setName(business.name());
        entity.setDescription(business.description());
        entity.setAddress(business.address());
        entity.setLatitude(business.latitude());
        entity.setLongitude(business.longitude());
        entity.setPriceRange(business.priceRange());
        entity.setPhone(business.phone());
        if (business.visitPoints() != null) {
            entity.setVisitPoints(business.visitPoints());
        }
        entity.setTags(findTags(business.tags()));
    }

    // El DTO tiene los nombres de las etiquetas, la entidad necesita las filas de Tag. Un tag desconocido se crea
    // (el propietario puede inventar los suyos). Sin espacios sobrantes, sin los vacíos y sin distinguir mayúsculas:
    // "Tapas" y "tapas" son el mismo tag
    private Set<Tag> findTags(Set<String> names) {
        Set<Tag> result = new HashSet<>();
        if (names != null) {
            for (String raw : names) {
                String name = raw == null ? "" : raw.trim();
                if (name.isEmpty()) {
                    continue;
                }
                if (name.length() > 50) {
                    throw new ErrorResponseException(HttpStatus.BAD_REQUEST,
                            ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "A tag name cannot have more than 50 characters"), null);
                }
                // Si no existe se inserta con ON CONFLICT DO NOTHING: otra request puede crearlo a la vez sin dar error
                Tag tag = tags.findFirstByNameIgnoreCaseOrderByIdAsc(name).orElseGet(() -> {
                    tags.insertIfAbsent(name);
                    return tags.findFirstByNameIgnoreCaseOrderByIdAsc(name).orElseThrow();
                });
                result.add(tag);
            }
        }
        return result;
    }

    private BusinessDTO toDTO(Business business) {
        return new BusinessDTO(
                business.getId(),
                business.getName(),
                business.getDescription(),
                business.getAddress(),
                business.getLatitude(),
                business.getLongitude(),
                business.getPriceRange(),
                business.getPhone(),
                business.getVisitPoints(),
                business.getAverageRating(),
                business.getRatingCount(),
                business.getTags().stream().map(Tag::getName).collect(Collectors.toSet()),
                business.getOwner() == null ? null : business.getOwner().getUsername(),
                business.getCreatedAt()
        );
    }
}