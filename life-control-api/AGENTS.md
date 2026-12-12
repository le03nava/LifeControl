# Life Control API — Developer Guide

## Tech Stack

| Component        | Technology                              |
|------------------|-----------------------------------------|
| Framework        | Spring Boot 4.2.0                      |
| Language         | Java 21                                 |
| Build Tool       | Gradle 9.x+                             |
| Database         | PostgreSQL                              |
| Cache            | Redis (default; in-memory or none via `spring.cache.type`) |
| Port             | 8082 (configurable via `SERVER_PORT`)   |
| Package          | `com.lifecontrol.api`                   |

> **Dependency versions are not written here.** They live in the shared catalog
> `gradle/libs.versions.toml` at the repository root (issue #894), which this module declares in its
> own `settings.gradle`: `./gradlew` in this module and in `api-gateway` resolve from that one file,
> so the Spring Boot patch above and every other managed version has exactly one home.
> `.github/scripts/tests/version-catalog.test.sh` fails when a version managed there is written back
> into a `build.gradle` or a `plugins` block.
>
> **Recorded skew, deliberately out of scope**: `keycloak-admin-client` resolves `26.0.13`, while
> `docker/docker-compose.yml` runs the Keycloak server `26.8.1` and both k8s trees declare `24.0.1`.
> The three numbers are stated here so nobody has to re-measure them, and they are **not** aligned
> by the catalog: the server images belong to the image pinning unit (#896), and the client's own
> version is "what the version is" for this line, which that unit's non-goals exclude. A change to
> either is a separate, reviewed decision.

---

## Architecture

### Layered + Cross-Cutting

```
Controller → Service → Repository   (primary flow)
         ↓
     Aspect → Event → Listener       (audit trail, events)
         ↓
    Config/Filter                     (cross-cutting: security, rate-limit, caching)
```

| Layer               | Responsibility                                       | Annotation                                  |
|---------------------|------------------------------------------------------|---------------------------------------------|
| **Controller**      | Handle HTTP requests, validate input, return responses | `@RestController`, `@RequestMapping`     |
| **Service**         | Business logic, transactions, coordination             | `@Service`, `@Transactional`              |
| **Repository**      | Data access, JPA operations                            | `@Repository` (Spring Data JPA)           |
| **Aspect**          | AOP cross-cutting (activity audit)                     | `@Aspect`, `@Around`                      |
| **Event/Listener**  | Domain events + side-effects                           | `ApplicationEvent`, `@TransactionalEventListener` |
| **Config/Filter**   | Infrastructure (rate-limit, caching, logbook)          | `@Configuration`, `OncePerRequestFilter`  |

### Domain-Driven Package Structure

Packages are organized **by domain**, not by layer:

```
com.lifecontrol.api/
├── company/                # Company + countries/regions/zones
│   ├── controller/
│   │   ├── CompanyController.java
│   │   ├── CompanyCountryController.java    (nested in CompanyController)
│   │   ├── CompanyRegionController.java
│   │   └── CompanyZoneController.java
│   ├── service/
│   │   ├── CompanyService.java
│   │   ├── CompanyCountryService.java
│   │   ├── CompanyRegionService.java
│   │   └── CompanyZoneService.java
│   ├── repository/
│   │   ├── CompanyRepository.java
│   │   ├── CompanyCountryRepository.java
│   │   ├── CompanyRegionRepository.java
│   │   └── CompanyZoneRepository.java
│   ├── model/
│   │   ├── Company.java
│   │   ├── CompanyCountry.java
│   │   ├── CompanyRegion.java
│   │   └── CompanyZone.java
│   ├── dto/
│   │   ├── CompanyRequest.java
│   │   ├── CompanyResponse.java
│   │   ├── CompanyCountry*.java
│   │   ├── CompanyRegion*.java
│   │   └── CompanyZone*.java
│   ├── exception/
│   │   ├── CompanyNotFoundException.java
│   │   ├── DuplicateCompanyException.java
│   │   ├── CompanyCountryNotFoundException.java
│   │   ├── CompanyRegionNotFoundException.java
│   │   ├── CompanyZoneNotFoundException.java
│   │   └── (Duplicate variants)
│   ├── event/
│   │   └── CompanyCreatedEvent.java
│   └── listener/
│       └── KeycloakGroupEventListener.java
├── country/                # Country catalog (enabled/disabled)
│   ├── controller/
│   │   └── CountryController.java
│   ├── service/
│   │   └── CountryService.java
│   ├── repository/
│   │   └── CountryRepository.java
│   ├── model/
│   │   └── Country.java
│   ├── dto/
│   │   ├── CountryRequest.java
│   │   └── CountryResponse.java
│   └── exception/
│       ├── CountryNotFoundException.java
│       └── DuplicateCountryException.java
├── usersadmin/             # Identity provider admin (Keycloak)
│   ├── controller/
│   │   ├── UsersAdminController.java
│   │   └── RolesController.java
│   ├── service/
│   │   └── UsersAdminService.java
│   ├── dto/
│   │   ├── RoleRequest.java, RoleResponse.java
│   │   ├── UserSearchResponse.java, UserAssignmentRequest.java
│   │   ├── PageResponse.java, ChildRoleRequest.java
│   │   └── AttributeValueRequest.java
│   └── identity/
│       ├── IdentityProvider.java           (interface)
│       ├── IdentityProviderException.java  (and subtypes)
│       ├── RoleDto.java, RoleScope.java, UserSearchDto.java
│       └── keycloak/
│           ├── KeycloakIdentityProvider.java  (implementation)
│           ├── KeycloakAdminProperties.java
│           └── KeycloakAdminConfig.java
├── activity/               # Audit trail (AOP-based)
│   ├── controller/
│   │   └── ActivityLogController.java
│   ├── service/
│   │   └── ActivityLogService.java
│   ├── repository/
│   │   ├── ActivityLogRepository.java
│   │   ├── ActivityEventRepository.java
│   │   └── ActivityProcessRepository.java
│   ├── model/
│   │   ├── ActivityLog.java
│   │   ├── ActivityEvent.java
│   │   └── ActivityProcess.java
│   ├── dto/
│   │   ├── ActivityLogResponse.java
│   │   └── ActivityLogFilter.java
│   ├── event/
│   │   └── ActivityLogEvent.java
│   ├── aspect/
│   │   └── ActivityLogAspect.java
│   ├── annotation/
│   │   └── ActivityLog.java
│   ├── listener/
│   │   └── ActivityLogEventListener.java
│   └── util/
│       └── PayloadSanitizer.java
├── common/                 # Shared utilities
│   ├── auth/
│   │   └── CurrentUserContext.java     (request-scoped, JWT-aware)
│   └── model/
│       └── Auditable.java              (createdAt/updatedAt base class)
├── config/                 # Infrastructure configuration
│   ├── security/
│   │   ├── SecurityConfig.java
│   │   └── JwtDecoderConfig.java
│   ├── cache/
│   │   └── CacheConfig.java                (manager selection + serializer)
│   ├── ratelimit/
│   │   ├── RateLimitConfig.java
│   │   ├── RateLimitFilter.java            (Bucket4j)
│   │   └── RateLimitProperties.java
│   ├── logbook/
│   │   ├── LogbookConfig.java              (Zalando Logbook)
│   │   └── SensitiveDataSanitizer.java
│   ├── filter/
│   │   ├── ContentCachingFilter.java
│   │   └── ContentCachingConfig.java
│   └── OpenAPIConfig.java
├── validation/             # Custom validators
│   ├── RFCValidator.java
│   └── ValidRFC.java
├── exception/
│   ├── GlobalExceptionHandler.java
│   ├── ResourceNotFoundException.java    (generic 404 base)
│   ├── ConflictException.java            (generic 409 base)
│   └── DuplicateResourceException.java   (409 base for duplicates)
└── LifeControlApiApplication.java
```

---

## API Conventions

### REST Endpoints

- **Prefix**: All domain endpoints use `/api/` prefix
- **ID Type**: `UUID` for all entity identifiers
- **HTTP Methods**: Follow REST conventions (GET, POST, PUT, PATCH, DELETE)
- **Pagination**: Use Spring Data `Pageable` with `@PageableDefault` — returns `Page<T>` envelope
- **Nested Resources**: Hierarchical paths for sub-resources (e.g. `/api/companies/{id}/countries/{cid}/regions`)
- **Soft Delete**: DELETE sets `enabled = false`; GET supports `?includeDisabled=true` to include them
- **PATCH**: Used for re-enabling soft-deleted resources
- **Employees are the exception**: `enabled = false` on an employee is a **revocation**, not just a registry
  flag — the required-role derivation, the membership projection (`company_*` claims) and the account all
  treat it as "no access", the disable enqueues a `DEACTIVATE` intent and the re-enable reconciles it
  (`EmployeeStatuses.isRevoked`, gap G41). The explicit request surface reads that same predicate, so
  `apply`/`resend` refuse a revoked employee and `deactivate` requires one (issue #535)

### Endpoint Map

| Prefix                                          | Access                    | Description                            |
|-------------------------------------------------|---------------------------|----------------------------------------|
| `/api/companies`                                | `lc-admin\|lc-company\|lc-company-read` | Company CRUD + search (paginated; `lc-company-read` is read-only)  |
| `/api/companies/{id}/countries`                 | `lc-admin\|lc-company\|lc-company-country\|lc-company-country-read` (read) / `lc-admin\|lc-company\|lc-company-country` (write, method-level) | Company-country associations |
| `/api/companies/{id}/countries/{cid}/regions`   | `lc-admin\|lc-company\|lc-company-country\|lc-company-region\|lc-company-region-read` (read) / `lc-admin\|lc-company\|lc-company-country\|lc-company-region` (write, method-level) | Regions within a company-country   |
| `/api/companies/{id}/countries/{cid}/regions/{rid}/zones` | `lc-admin\|lc-company\|lc-company-country\|lc-company-region\|lc-company-zone\|lc-company-zone-read` (read) / `lc-admin\|lc-company\|lc-company-country\|lc-company-region\|lc-company-zone` (write, method-level) | Zones within a region              |
| `/api/companies/{id}/countries/{cid}/regions/{rid}/zones/{zid}/stores` | `lc-admin\|lc-company\|lc-company-country\|lc-company-region\|lc-company-zone\|lc-company-store\|lc-company-store-read` (read) / `lc-admin\|lc-company\|lc-company-country\|lc-company-region\|lc-company-zone\|lc-company-store` (write, method-level) | Stores within a zone               |
| `/api/countries, /api/measure-units, /api/payment-methods, /api/currencies, /api/statuses, /api/status-types` | authenticated (read) / `lc-admin\|lc-country\|lc-measure-unit\|lc-payment-method\|lc-currency\|lc-status\|lc-status-type` (write) | Catalog CRUD — method-level `@PreAuthorize` (`Roles.ADMIN` + domain role for writes) |
| `/api/currencies`                               | authenticated (read)                  | Platform currency catalog (`currency`, `V57`). Enabled codes only unless `?includeDisabled=true`. Two things are its own: the key **is** the code, so the path is `/{code}` and a code is never renamed; and retiring is `PATCH …/{code}/enable`, because five FK columns point at the row, so a `DELETE` of a referenced code is **409**. Every write evicts the `currencies` region |
| `/api/activity-logs`                            | `lc-admin`                 | Audit trail query (paginated, filterable) |
| `/api/purchase-orders`                          | authenticated (read) / `lc-admin\|lc-sales` (write, method-level) | Purchase order CRUD + line items (sales "orders" domain); a line's variant is resolved **inside the company that owns the order's store**, so a variant of another tenant is a 404 and nothing is written |
| `/api/goods-receipts`                           | `lc-admin\|lc-company\|lc-company-country\|lc-company-region\|lc-company-zone\|lc-company-store\|lc-receiving` (write) / same set + `lc-company-store-read` (read, method-level) | Goods receipts (receptions): register against a purchase order (`POST`, 201) and read (paginated list + `GET /{id}`); non-admins are scoped to their `company_store_id` claim, and the receipt refuses a variant the receiving store's company does not own (404, no stock and no ledger row) |
| `/api/suppliers`                                | authenticated (read) / `lc-admin\|lc-product-supplier` (write, method-level) | Supplier CRUD (soft delete) |
| `/api/companies/{id}/products`                  | authenticated (read) / `lc-admin` (write, method-level) / `lc-admin\|lc-product-supplier` (supplier assignment) / `lc-admin\|lc-sales` (variants, method-level) | Company-scoped product catalog, supplier assignments, product variants; a product of another company is a 404 on every path, and the SKU is unique per company |
| `/api/product-variants/search`                  | `lc-admin\|lc-sales`       | Product variant search; scoped to a company store **and** to that store's company (derived zone → region → country), which is a query predicate, so a variant of another tenant stocked at the store never appears |
| `/api/variants/{variantId}/stores/{storeId}`    | `lc-admin\|lc-sales` (write, method-level) | Per-store stock and pricing of a variant; a stock change writes the sellable aggregate, the store's sales-location balance and a ledger movement (W3-D14), and is refused when the store has no inventory settings. The pair is one company's or it does not exist: a variant of another tenant in this store is a 404 and writes nothing, because no constraint can express that pair (`company_stores` carries no `company_id`) |
| `/api/companies/{id}/countries/{cid}/regions/{rid}/zones/{zid}/stores/{sid}/inventory-settings` | `lc-admin\|lc-company\|lc-company-country\|lc-company-region\|lc-company-zone\|lc-company-store` (write) / same set + `lc-company-store-read` (read, method-level) | A store's receiving and sales locations; the sales location is where a manual stock increase lands and the first location a sale drains |
| `/api/companies/{id}/countries/{cid}/regions/{rid}/zones/{zid}/stores/{sid}/store-locations` | `lc-admin\|lc-company\|lc-company-country\|lc-company-region\|lc-company-zone\|lc-company-store\|lc-company-store-read` (read) | Enabled locations of a store, the picker source for its inventory settings |
| `/api/customers, /api/sales-orders, /api/shifts, /api/promotions` | `lc-admin\|lc-sales` (method-level) | Sales domain — customers, sales orders, shifts, promotions; a sales-order line's variant must belong to the company that owns the order's store (404 otherwise, with no line, no deduction and no total recalculation) |
| `/api/fiscal-documents` | `lc-admin\|lc-sales` (issue, reprint and cancellation, method-level) / `lc-admin` (reconciliation) | A completed sale's CFDI: the document over HTTP, its byte-identical reprint, its cancellation, and — since #929 — the reconciliation of a cancellation the authority has not decided (`POST /{id}/cancellation/reconciliation`, answering 200 for every pass it could ask, because accepted, rejected, still-pending and refused-registration are all answers). A submitted cancellation is a `CANCELLATION_PENDING` row carrying the pointer and the motive, **never** a `CANCELLED` one, so the sale still reads invoiced until the authority decides; a second cancellation of that document is a 409 **before** the PAC is called, and a settled pass is idempotent because it answers from the row instead of asking again |
| `/api/users-admin/users`                        | `admin`                   | Keycloak user search, roles, attributes |
| `/api/users-admin/roles`                        | `admin`                   | Keycloak realm/client role CRUD       |

> Role name literals live in `com.lifecontrol.api.common.security.Roles` and must be referenced from
> `@PreAuthorize` (e.g. `Roles.COUNTRY`, `Roles.ADMIN`). Bare `lc-*` / `life-control-*`
> literals must not appear in controller annotations.

### OpenAPI Documentation

Use OpenAPI annotations (`@Tag`, `@Operation`, `@ApiResponse`) on all controllers.

```java
@RestController
@RequestMapping("/api/companies")
@Tag(name = "Company Management", description = "API for managing companies")
@PreAuthorize("hasAnyRole('lc-admin','lc-company','lc-company-country','lc-company-read')")
public class CompanyController {

    @GetMapping
    @Operation(summary = "Get all companies", description = "Returns a paginated list, optionally filtered by search term")
    public ResponseEntity<Page<CompanyResponse>> getAllCompanies(
            @PageableDefault(size = 12) Pageable pageable,
            @RequestParam(required = false) String search) {
        return ResponseEntity.ok(companyService.getAllCompanies(pageable, search));
    }
}
```

### HTTP Status Codes

| Status              | Usage                                           |
|---------------------|-------------------------------------------------|
| `200 OK`            | Successful GET, PUT, PATCH                      |
| `201 Created`       | Successful POST                                 |
| `204 No Content`    | Successful DELETE                               |
| `400 Bad Request`   | Validation errors (`MethodArgumentNotValidException`) |
| `403 Forbidden`     | `AccessDeniedException` (insufficient role)     |
| `404 Not Found`     | Resource not found                              |
| `409 Conflict`      | Duplicate resource (RFC, companyKey, code)      |
| `429 Too Many Requests` | Rate limit exceeded (users-admin endpoints) |
| `503 Service Unavailable` | Identity provider connection failure      |

---

## Coding Patterns (NO Lombok)

**This project does NOT use Lombok.** Use modern Java features instead.

### Constructor Injection (explicit)

```java
// ✅ CORRECTO — constructor injection manual
@RestController
public class CompanyController {

    private final CompanyService companyService;

    public CompanyController(CompanyService companyService) {
        this.companyService = companyService;
    }
}

// ❌ INCORRECTO — no usar @RequiredArgsConstructor ni @Autowired
```

### Records for DTOs

```java
// ✅ CORRECTO — record puro para DTOs
public record CompanyResponse(
    UUID id,
    String companyKey,
    String companyName,
    Integer tipoPersonaId,
    String razonSocial,
    String rfc,
    String phone,
    String email,
    Boolean enabled,
    LocalDateTime createdAt,
    LocalDateTime updatedAt
) {}

// ❌ INCORRECTO — no usar @Data, @Builder, @Value
```

Record request DTOs can include compact constructors for defaults:

```java
public record CompanyRequest(
    @NotBlank String companyKey,
    @NotBlank @ValidRFC String rfc,
    // ...
    Boolean enabled
) {
    public CompanyRequest {
        if (enabled == null) {
            enabled = true;
        }
    }
}
```

### Entities with Manual Getters/Setters + Builder

```java
// ✅ CORRECTO — Entity con getters/setters + builder estático
@Entity
@Table(name = "companies")
public class Company extends Auditable {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "company_name", nullable = false)
    private String companyName;

    // Default constructor for JPA
    public Company() {}

    // Manual getters / setters
    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public String getCompanyName() { return companyName; }
    public void setCompanyName(String companyName) { this.companyName = companyName; }

    // Builder pattern
    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private final Company company = new Company();
        public Builder companyName(String name) { company.companyName = name; return this; }
        // ...
        public Company build() { return company; }
    }
}
```

### Auditable Base Class

All entities extend `Auditable` for automatic `createdAt`/`updatedAt` timestamps via `@PrePersist`/`@PreUpdate`:

```java
@MappedSuperclass
public abstract class Auditable {
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    // Getters — public
    // Setters — protected (builder access only)
}
```

### Use `var` for Local Variables

```java
// ✅ CORRECTO — inferencia de tipo con var
var company = companyRepository.findById(id);
var companies = companyRepository.findAll();
for (var c : companies) { ... }
```

### Transaction Management

```java
@Service
public class CompanyService {

    @Transactional(readOnly = true)
    public Page<CompanyResponse> getAllCompanies(Pageable pageable, String search) {
        return companyRepository.findBySearchTerm(search.trim(), pageable)
                .map(this::toResponse);
    }

    @Transactional
    public CompanyResponse createCompany(CompanyRequest request) {
        var company = Company.builder()
                .companyKey(request.companyKey())
                .companyName(request.companyName())
                .build();
        var saved = companyRepository.save(company);
        eventPublisher.publishEvent(new CompanyCreatedEvent(this, saved.getId(), ...));
        return toResponse(saved);
    }
}
```

### Exception Hierarchy (generic categories + domain subclasses)

Exceptions live in `com.lifecontrol.api.exception` as three generic, parametrizable categories:

```java
public class ResourceNotFoundException extends RuntimeException {          // 404
    public ResourceNotFoundException(String message) { super(message); }
    public <T> ResourceNotFoundException(Class<T> resource, UUID id) {
        super(resource.getSimpleName() + " not found with id: " + id);
    }
}

public class ConflictException extends RuntimeException {                   // 409
    public ConflictException(String message) { super(message); }
}

public class DuplicateResourceException extends ConflictException {        // 409
    public DuplicateResourceException(String message) { super(message); }
}
```

Domain exceptions extend the matching generic base and stay as thin, semantic aliases:

```java
public class CompanyNotFoundException extends ResourceNotFoundException {
    public CompanyNotFoundException(UUID id) {
        super("Company not found with id: " + id);
    }
}

public class DuplicateCountryException extends DuplicateResourceException {
    public DuplicateCountryException(String message) { super(message); }
}

public class InvalidStatusTransitionException extends ConflictException {
    public InvalidStatusTransitionException(String from, String to) {
        super("Invalid status transition: " + from + " → " + to);
    }
}
```

`GlobalExceptionHandler` resolves them **by inheritance** — one handler per category, never one per class.
The identity-provider hierarchy (`IdentityProviderException` + its sealed subtypes) is intentionally
kept separate because those errors carry provider-specific semantics and status codes (404/409/503).

### CurrentUserContext for Auth-Aware Services

For services that need to check the current user's roles or company access at the domain level (not just controller `@PreAuthorize`):

```java
@Service
public class CompanyService {
    private final CurrentUserContext currentUserContext;

    @Transactional(readOnly = true)
    public Page<CompanyResponse> getAllCompanies(Pageable pageable, String search) {
        if (!currentUserContext.isAdmin()) {
            // Country-role user: scope to assigned companies via company_id claim
            var companyIds = currentUserContext.getCompanyIds();
            // ...
        }
    }
}
```

`CurrentUserContext` is a request-scoped proxy that lazily extracts `company_id`, roles, `sub`, and `preferred_username` from the JWT.

---

## Validation

### Jakarta Bean Validation

Use `jakarta.validation` constraints on record DTOs. Validation error responses include per-field error maps with `status`, `message`, `path`, `timestamp`, and `correlationId`.

```java
public record CompanyRequest(
    @NotBlank(message = "companyKey is required")
    @Size(max = 50) String companyKey,

    @NotBlank @ValidRFC String rfc,

    @Min(1) @Max(5) Integer tipoPersonaId,

    @Email @Size(max = 100) String email
) {}
```

```java
@PostMapping
public ResponseEntity<CompanyResponse> createCompany(@Valid @RequestBody CompanyRequest request) {
    // ...
}
```

### Custom Validator: @ValidRFC

Validates Mexican RFC format (3-4 letters + 6 digits + 3 homoclave characters). The homoclave's **last** character must be a digit or the letter `A`: the stamping authority refuses anything else with `CFDI40143`, so the boundary refuses it before the document is prepared. Accepts `null` — pair with `@NotBlank` for required fields.

---

## Security & Authorization

Role-based access:

| Role                   | Authority                          | Scope                          |
|------------------------|------------------------------------|--------------------------------|
| `lc-admin`             | `ROLE_lc-admin`                    | Full CRUD on all domains, activity log access, purchase order writes |
| `lc-company`           | `ROLE_lc-company`                  | Scoped by `company_id` JWT claim, full CRUD on assigned companies |
| `lc-company-read`      | `ROLE_lc-company-read`             | Read-only GET access to companies, scoped by `company_id` JWT claim |
| `lc-company-country`   | `ROLE_lc-company-country`          | Scoped by `company_id`, CRUD on company-country associations |
| `lc-company-country-read` | `ROLE_lc-company-country-read`  | Read-only GET on company-country associations, scoped by `company_id` |
| `lc-company-region`    | `ROLE_lc-company-region`           | Scoped by `company_id`, CRUD on company-country regions |
| `lc-company-region-read` | `ROLE_lc-company-region-read`   | Read-only GET on regions, scoped by `company_id` |
| `lc-company-zone`      | `ROLE_lc-company-zone`             | Scoped by `company_id`, CRUD on company regions' zones |
| `lc-company-zone-read` | `ROLE_lc-company-zone-read`        | Read-only GET on zones, scoped by `company_id` |
| `lc-company-store`     | `ROLE_lc-company-store`            | Scoped by `company_id`, CRUD on company zones' stores |
| `lc-company-store-read` | `ROLE_lc-company-store-read`     | Read-only GET on stores, scoped by `company_id` |
| `lc-receiving`         | `ROLE_lc-receiving`                | Store-scoped reception (goods receipts): create + read, scoped by the `company_store_id` claim path — see the claim dependency in [Keycloak Role Setup](#keycloak-role-setup) |
| `lc-country`           | `ROLE_lc-country`                  | Write access to country catalog (read requires any authenticated user) |
| `lc-status`            | `ROLE_lc-status`                   | Write access to status values (read requires any authenticated user) |
| `lc-status-type`       | `ROLE_lc-status-type`              | Write access to status types (read requires any authenticated user) |
| `lc-payment-method`    | `ROLE_lc-payment-method`           | Write access to payment methods (read requires any authenticated user) |
| `lc-measure-unit`      | `ROLE_lc-measure-unit`             | Write access to measure units (read requires any authenticated user) |
| `lc-currency`          | `ROLE_lc-currency`                 | Write access to the currency catalog (read requires any authenticated user) |
| `lc-product-supplier`  | `ROLE_lc-product-supplier`         | Supplier CRUD (soft delete) and product-supplier assignment endpoints |
| `lc-sales`             | `ROLE_lc-sales`                    | Sales domain: customers, sales orders, purchase orders, shifts, promotions, product variants |
| `admin`                | `ROLE_admin`                       | Users-admin endpoints (Keycloak admin) |

> **The legacy realm roles are retired.** `life-control-admin` and `life-control-country` are gone:
> `CurrentUserContext#isAdmin()` accepts `lc-admin` only, `isCountryRole()` no longer exists, and
> `keycloak-setup.sh` provisions only the `admin` realm role. A token that still carried a legacy
> realm role grants nothing. See `odd/tasks/retire-legacy-realm-roles.md`.

### Architecture

1. **JWT Decoder** (`JwtDecoderConfig`): Validates signature via JWK Set URI and timestamp, the `iss` claim against an issuer allowlist (`JwtIssuerAllowlistValidator`, mirroring the gateway) and the `aud` claim against `JwtAudienceValidator`. The issuer allowlist comes from `keycloak.allowed-issuers` and by default includes the public browser issuer (`KEYCLOAK_ISSUER_URI`) plus the internal issuer (`keycloak.uri`, from `KEYCLOAK_URI`). This lets tokens minted for the browser issuer pass while the signature is still verified against the internal JWK set. The audience comes from `keycloak.allowed-audiences` (default `life-control-api`) and a **missing** `aud` is a rejection, not a pass; `keycloak-setup.sh` is what makes the realm emit it, through the `api-audience` mapper.
2. **Role Mapping**: `realm_access.roles` → `ROLE_<name>`, plus `resource_access.<client>.roles` for the clients listed in `keycloak.authority-client-ids` (default `${keycloak.app.client-id}`, i.e. `life-control-client`) → `ROLE_<name>`, via custom `JwtAuthenticationConverter`. It is **not** `resource_access.<azp>`: keying on the token's own `azp` let a role named `lc-admin` in any other client of the realm become API authority.
3. **Company ID Claim**: `company_id` claim (single UUID or comma-separated) parsed by `CurrentUserContext` for scoped access.
4. **Controller Guards**: `@PreAuthorize` at class level on CompanyController. Method-level `@PreAuthorize` on CompanyCountryController: write endpoints (`POST`, `PUT`, `DELETE`) require `lc-admin`/`lc-company`/`lc-company-country`; read endpoint (`GET`) also allows `lc-company-country-read`.
5. **Service-Level Checks**: `currentUserContext.verifyCompanyAccess(id)` in service logic.
6. **Endpoint-Level Rules**: `SecurityConfig` enforces `ROLE_admin` for `/api/users-admin/**`.

```java
// SecurityConfig
.authorizeHttpRequests(auth -> auth
    .requestMatchers(PUBLIC_URLS).permitAll()
    .requestMatchers("/api/users-admin/**").hasAuthority("ROLE_admin")
    .requestMatchers("/api/**").authenticated()
    .anyRequest().permitAll())
```

### Tenant-scope exemption list (`TenantScopeFilter`)

`TenantScopeFilter` refuses a request whose token carries **more than one scope value** on any path that
is not on its closed `TENANT_AGNOSTIC_PATHS` list, and it refuses **before routing** — so the answer is a
403 that looks like a permissions problem and is actually a missing list entry. Every platform catalog is
on that list (`/api/countries`, `/api/measure-units`, `/api/currencies`, `/api/companies`, …), and adding a
catalog endpoint without adding its path is the trap: the controller, its service and its security test
can all be green while a real multi-claim token gets 403.

`TenantScopeFilterIntegrationTest` pins each entry, and the new entry's case is written to **fail with 403
first** — that observation is the only proof the entry is what makes it work.

### Role Setup in Keycloak

| Property          | Value                    |
|-------------------|--------------------------|
| Realm             | `life-control-realm`     |
| Role Name         | `lc-admin`               |
| Role Type         | Client Role of `life-control-client` |
| Additional Roles  | `admin` (realm role) |

On company creation, a Keycloak group `company-<sanitized-name>` is auto-created via `@TransactionalEventListener`.

---

## Exception Handling

### GlobalExceptionHandler

Standardized error responses with `status`, `message`, `path`, `timestamp`, and `correlationId` (trace ID from Micrometer Tracing). Handlers are declared **by category** and resolve domain exceptions by inheritance (no per-class handlers).

```java
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(ResourceNotFoundException.class)          // 404 — all *NotFoundException
    public ResponseEntity<ErrorResponse> handleNotFound(ResourceNotFoundException ex) {
        return buildErrorResponse(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    @ExceptionHandler(ConflictException.class)                   // 409 — duplicates + state conflicts
    public ResponseEntity<ErrorResponse> handleConflict(ConflictException ex) {
        return buildErrorResponse(HttpStatus.CONFLICT, ex.getMessage());
    }

    @ExceptionHandler({IllegalArgumentException.class, InvalidSalesOrderChargeException.class})
    public ResponseEntity<ErrorResponse> handleBadRequest(RuntimeException ex) {   // 400
        return buildErrorResponse(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    @ExceptionHandler(IdentityProviderNotFoundException.class)   // identity provider category
    public ResponseEntity<ErrorResponse> handleIdentityProviderNotFound(IdentityProviderNotFoundException ex) {
        return buildErrorResponse(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    @ExceptionHandler(IdentityProviderConflictException.class)
    public ResponseEntity<ErrorResponse> handleIdentityProviderConflict(IdentityProviderConflictException ex) {
        return buildErrorResponse(HttpStatus.CONFLICT, ex.getMessage());
    }

    @ExceptionHandler(IdentityProviderConnectionException.class)
    public ResponseEntity<ErrorResponse> handleIdentityProviderConnection(IdentityProviderConnectionException ex) {
        logger.error("Identity provider connection failure", ex);
        return buildErrorResponse(HttpStatus.SERVICE_UNAVAILABLE, "Identity provider temporarily unavailable");
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)       // 400 — validation
    public ResponseEntity<ValidationErrorResponse> handleValidationErrors(MethodArgumentNotValidException ex) {
        var errors = new HashMap<String, String>();
        ex.getBindingResult().getFieldErrors().forEach(fe -> errors.put(fe.getField(), fe.getDefaultMessage()));
        return ResponseEntity.badRequest().body(
                new ValidationErrorResponse(400, "Validation failed", errors, getCurrentPath(), LocalDateTime.now(), getCorrelationId()));
    }

    @ExceptionHandler(AccessDeniedException.class)                // 403
    public ResponseEntity<ErrorResponse> handleAccessDenied(AccessDeniedException ex) {
        return buildErrorResponse(HttpStatus.FORBIDDEN, "Access denied");
    }

    @ExceptionHandler(Exception.class)                            // 500 — fallback
    public ResponseEntity<ErrorResponse> handleGenericException(Exception ex) {
        logger.error("Unhandled exception", ex);
        return buildErrorResponse(HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred");
    }

    public record ErrorResponse(int status, String message, String path, LocalDateTime timestamp, String correlationId) {}
    public record ValidationErrorResponse(int status, String message, Map<String, String> errors, String path, LocalDateTime timestamp, String correlationId) {}
}
```

Handler categories: NotFound (`ResourceNotFoundException`), Duplicate/Conflict (`ConflictException`, incl. `DuplicateResourceException`), BadRequest (`IllegalArgumentException`, `InvalidSalesOrderChargeException`), IdentityProvider (`IdentityProviderNotFoundException`, `IdentityProviderConflictException`, `IdentityProviderConnectionException`), Validation (`MethodArgumentNotValidException`), AccessDenied (`AccessDeniedException`), and the generic `Exception` fallback.

---

## Cross-Cutting Infrastructure

### Rate Limiting (Bucket4j)

- Applied to `/api/users-admin/*` via `RateLimitFilter` at `HIGHEST_PRECEDENCE`
- Token-bucket per endpoint with configurable capacity and duration
- Internal IP whitelist (CIDR support)
- Adds `X-RateLimit-*` headers; returns 429 with `Retry-After`

```properties
app.rate-limit.enabled=true
app.rate-limit.internal-ip-whitelist=127.0.0.1,::1
app.rate-limit.endpoints./api/users-admin/users.max-requests=60
app.rate-limit.endpoints./api/users-admin/users.duration=1m
```

### HTTP Request/Response Logging (Zalando Logbook)

- Body outside `dev`: `SensitiveDataSanitizer.bodyFilter()` answers the fixed `[REDACTED]`
  instead of the body, so no request/response content reaches the log whatever its content
  type. The field-level filter below only runs on the `dev` profile
- On `dev` only: `Authorization` and an `access_token` query parameter become `XXX`; `cookie`,
  `set-cookie`, `x-csrf-token`, `x-xsrf-token` and `x-api-key` become `[REDACTED]`; JSON
  string fields named `password`, `secret`, `token`, `access_token`, `refresh_token`,
  `client_secret`, `api_key`, `secret_key` or `private_key` become `[REDACTED]`. That field
  filter is partial, so on `dev` non-JSON bodies, non-string JSON values of those names,
  headers outside the list above and any query parameter other than `access_token` are still
  emitted
- Volume: every exchange on the `dev` profile, and only a status `>= 400` on every other
  profile (`LogbookConfig.logbookStrategy`)
- Fail-closed profile guard: `LogbookProfileGuard`, registered in
  `src/main/resources/META-INF/spring.factories`, refuses to start when the effective profile
  is `dev` and `SPRING_PROFILES_ACTIVE` was never declared, and the failure names the variable.
  A bare `./gradlew bootRun` therefore fails; declare the profile as shown under Profiles
- Emits at TRACE: the `org.zalando.logbook.Logbook` logger in `logback-spring.xml` enables
  it, and `LogbookLogbookLoggerPinningTest` fails if that line is weakened

### Activity Audit Trail (AOP)

- `@Aspect` auto-logs every `@RestController` invocation
- Resolves process from package (e.g. `company` → `COMPANY`) and event from HTTP method (GET → READ, POST → CREATE, etc.)
- **A new controller package needs its process seeded in `activity_processes`, or its entries are discarded with only a WARN** — invisible, because a dropped row and a request that produced none look identical. `ProcessNameResolver` derives the name from the package segment, and `ActivityLogIntegrationTest` derives the same names from the production controllers, so the suite goes red on the next domain added without a seed (`V27` closed it for `HR`, `PROVISIONING`, `GOODSRECEIPT`; `V78` for `CURRENCY`). A focused test run will not catch it: the guard lives in the full suite
- Override with `@ActivityLog(process = "CUSTOM", event = "CUSTOM")`
- Best-effort: never fails the original request
- Requires `ContentCachingFilter` to read request body multiple times

### Caching (Spring Cache)

- The manager is chosen by `spring.cache.type`, and this module declares no
  `spring-boot-starter-cache`, so nothing else supplies one: `redis` (also what an absent value
  means) is a `RedisCacheManager` with a 1-hour TTL, shared by every instance; `simple` is the
  in-memory `SimpleCacheManager` the `test` profile selects; `none` disables caching.
- Cached regions: `countries`, `currencies`, `statusTypes`, `statuses`, `measureUnits`, `paymentMethods`,
  `seniorityLevels`. `currencies` is one region holding one entry per shape of its read
  (`includeDisabled` false and true), because the two are different answers: an entry of one served to
  the other is the failure `CurrencyServiceCacheTest` pins. Every write evicts the whole region
  (`@CacheEvict(allEntries = true)`, since `odd/tasks/currency-catalog-abm.md`), because once the
  API can change a row the cache is no longer permanent — the parameter above is why the
  eviction is `allEntries` and not a single key. The company-scoped store-tree catalogs
  (`companyRegions`, `companyZones`) are
  deliberately **not** cached: their reads run a scope check whose *result* depends on the caller —
  the claim-filtered list for a region-scoped caller, the whole country for a broader one — so an
  entry warmed by one caller was served to the other, and a cache hit skipped the check entirely
  (record **G12** of `odd/tasks/hr-org-structure.md`). This is the same rule the company-scoped HR
  reads apply, and `CompanyRegionServiceScopedReadCacheTest` / `CompanyZoneServiceScopedReadCacheTest`
  pin it through the Spring proxy, which is where a cache annotation would take effect.
- A cached value must be reconstructible by the Jackson 3 cache serializer, because a Redis read
  has no declared type to fall back on: `CacheValueCodecTest` fails when a `@Cacheable` return type
  has no registered representative. A cached `Page` cannot be deserialized — the `statusTypes`
  region caches a `StatusTypePage` (content plus total) instead.
- A Redis outage is bounded and must not take the service down. `spring.data.redis.timeout=2s` caps
  how long a cached read waits — unset, Lettuce waits 60s and every request fails that slowly.
  `management.health.redis.enabled=false` keeps Redis out of `/actuator/health`, which is what the
  container healthcheck reads: with the indicator on, a Redis outage marks the whole service
  unhealthy and takes down the endpoints that never read the cache (only the six regions above
  are cached). The cost is deliberate — the health endpoint no longer reports Redis, so that signal
  lives in the log and in the failing reads. `RedisOutagePolicyTest` pins both settings against the
  shipped `application.properties`.

### Observability

| Concern             | Implementation                     |
|---------------------|------------------------------------|
| Metrics             | Micrometer + Prometheus (`/actuator/prometheus`) |
| Tracing             | Micrometer Tracing on the OpenTelemetry bridge, exported over OTLP/HTTP to Tempo (`OTLP_TRACING_ENDPOINT`, default `http://localhost:4318/v1/traces`). No Brave, no Zipkin: `docker/config/tempo/tempo.yml` deliberately declares no `zipkin` receiver |
| Sampling            | `management.tracing.sampling.probability=${TRACING_SAMPLING_PROBABILITY:0.1}` in **every** profile, prod included: `application-prod.properties` carries the same placeholder instead of a literal, so `docker/.env.prod`'s `0.01` reaches the running service |
| Log Aggregation     | Loki (Loki4j appender)             |
| Log Level           | `logging.level.root=${LOG_LEVEL:INFO}`, so compose's `LOG_LEVEL` decides the root level without a rebuild; `logback-spring.xml` binds `<root>` to that property and cannot outvote it |
| Correlation IDs     | `traceId`/`spanId` in MDC, included in error responses. `logging.pattern.correlation` feeds Boot's `${LOG_CORRELATION_PATTERN}` into the Loki message format, the console pattern prints `[traceId,spanId]` on every line, and the appender labels streams by `application`, `host` and `level` |
| Provisioning queue  | `access_provisioning_tasks{state}` (one series per `AccessProvisioningTaskStatus`) plus `access_provisioning_oldest_pending_age_seconds`, refreshed every 15s. The age counts from `requested_at`, not `next_attempt_at`, so a row waiting out a retry backoff can legitimately reach `WORKER_MAX_DELAY_SECONDS` (3600s): an alert threshold below that ceiling fires on correct behaviour |
| Health              | `/actuator/health` (Redis is excluded on purpose — see Caching) |

---

## Testing Patterns

### Integration Tests (Testcontainers PostgreSQL)

Tests that validate real persistence or SQL constraints extend
`com.lifecontrol.api.support.AbstractPostgresIntegrationTest`. It starts a shared
`PostgreSQLContainer` per JVM, repoints the datasource, and enables Flyway so the
schema is built from the production migrations (`V1`→`V15`).

```java
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("Sales Order Integration Tests")
class SalesOrderIntegrationTest extends AbstractPostgresIntegrationTest {
    // ...
}
```

Requires a running Docker daemon. Use the H2 default stack for `@WebMvcTest`
slices, unit tests, and AOP/cache tests backed by mocked repositories.

### Controller Tests (MockMvc Standalone)

```java
@ExtendWith(MockitoExtension.class)
@DisplayName("CompanyController Tests")
class CompanyControllerTest {

    private MockMvc mockMvc;
    private ObjectMapper objectMapper;

    @Mock private CompanyService companyService;
    @InjectMocks private CompanyController companyController;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(companyController)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new PageableHandlerMethodArgumentResolver())
                .build();
        objectMapper = JsonMapper.builder().build();
    }

    @Nested
    @DisplayName("PUT /api/companies/{id}")
    class UpdateCompanyTests {

        @Test
        @DisplayName("should return 200 OK with updated company")
        void updateCompany_Success() throws Exception {
            when(companyService.updateCompany(eq(id), any(CompanyRequest.class)))
                    .thenReturn(testCompanyResponse);

            mockMvc.perform(put("/api/companies/{id}", id)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(testCompanyRequest)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.companyName").value("Test Company"));
        }
    }
}
```

### Service Tests

```java
@ExtendWith(MockitoExtension.class)
@DisplayName("CompanyService Tests")
class CompanyServiceTest {

    @Mock private CompanyRepository companyRepository;
    @InjectMocks private CompanyService companyService;

    @Nested
    @DisplayName("getCompanyById")
    class GetCompanyByIdTests {

        @Test
        @DisplayName("should return company when found")
        void shouldReturnCompany_WhenFound() {
            var id = UUID.randomUUID();
            var company = Company.builder().id(id).companyName("Test").build();
            when(companyRepository.findById(id)).thenReturn(Optional.of(company));

            var result = companyService.getCompanyById(id);

            assertThat(result).isNotNull();
            assertThat(result.companyName()).isEqualTo("Test");
        }
    }
}
```

### Security Tests (MockMvc + @WithMockUser)

```java
@ExtendWith(MockitoExtension.class)
class CompanyControllerSecurityTest {
    // Tests for @PreAuthorize with mock JWT roles
    // Verify 403 when missing required role
}
```

---

## Development Commands

### Build and Run

```bash
# Build (compile + test)
./gradlew build

# Run application (the profile variable is mandatory — the LogbookProfileGuard refuses to
# start on the built-in dev default, see Profiles below)
SPRING_PROFILES_ACTIVE=dev ./gradlew bootRun

# Run tests
./gradlew test

# Package JAR
./gradlew bootJar

# Clean build
./gradlew clean build
```

### Test Selection

```bash
# Specific test class
./gradlew test --tests "com.lifecontrol.api.company.controller.CompanyControllerTest"

# Specific nested test
./gradlew test --tests "com.lifecontrol.api.company.controller.CompanyControllerTest.UpdateCompanyTests"

# Skip tests
./gradlew build -x test
```

### Profiles

```bash
# Dev — mandatory: a bare `./gradlew bootRun` is refused by the LogbookProfileGuard
# instead of silently enabling full request/response body logging
SPRING_PROFILES_ACTIVE=dev ./gradlew bootRun

# Production
./gradlew bootRun --args='--spring.profiles.active=prod'

# Test profile — pinned in build.gradle for the whole suite; this explicit form also works
SPRING_PROFILES_ACTIVE=test ./gradlew test
```

---

## Database

### Migrations (Flyway)

The database schema is managed by **Flyway** — the single source of truth for DDL.
Migrations live in `src/main/resources/db/migration/` and are versioned:

| Migration | Description |
|-----------|-------------|
| `V1__baseline_schema.sql` | Full baseline schema (all tables in dependency order) |
| `V2__seed_countries.sql`  | Seed data: MX/CO/US countries (idempotent) |
| `V3__seed_reference_data.sql` | Seed data: status types/statuses, activity processes/events, measure units, payment methods, "Cliente General" customer (idempotent) |
| `V4__seed_activity_processes.sql` | Seed data: the activity processes the audit aspect derives (idempotent) |
| `V5__store_areas.sql` | Store location tree, level 2: areas |
| `V6__store_zones.sql` | Store location tree, level 3: zones |
| `V7__store_locations.sql` | Store location tree, level 4: locations (the leaf inventory balances hang off) |
| `V8__store_optimistic_locking.sql` | JPA `@Version` column on the mutable store-tree tables |
| `V9__purchase_order_detail_variant.sql` | Optional `product_variant_id` on `purchase_order_details` |
| `V10__inventory.sql` | Per-location balances (`product_variant_locations`) + the append-only `inventory_movements` ledger |
| `V11__store_inventory_settings.sql` | Per-store receiving and sales locations (`store_inventory_settings`) |
| `V12__goods_receipts.sql` | Goods-receipt documents (`goods_receipts`, `goods_receipt_items`) |
| `V13__product_variant_store_stock.sql` | Per-store stock and pricing split out of `product_variants` into `product_variant_store_stock` |
| `V14__product_variant_definition.sql` | `product_variants` becomes the global variant definition; drops the legacy per-store columns (**destructive — D5**) |
| `V15__inventory_balance_reset.sql` | Truncate reset of the three inventory balance tables for the `aggregate = SUM(locations)` cutover (W3-D15) |

Key settings (`application.properties`):

- **DDL**: `spring.jpa.hibernate.ddl-auto=none` (schema managed via Flyway migrations)
- **SQL init**: `spring.sql.init.mode=never` (`schema.sql` no longer used)
- **Baseline**: `spring.flyway.baseline-on-migrate=true` + `spring.flyway.baseline-version=0` — a database created from scratch is **not empty** when Flyway reaches it (`docker/postgres-init/lifecontrol-roles.sql` creates `task_employee_company(uuid)` in `public` while the image boots), and version 1 would record `V1` as applied **without running it**, so a fresh volume could never initialize (issue #722). Version 0 applies the whole chain `V1`→head. A database that already has a history is unaffected: `baseline-on-migrate` only fires when the history table is absent. A database seeded **before** Flyway existed gets an explicit one-time operator `flyway baseline -baselineVersion=1` instead of a delivered default. `FlywayDeliveryBaselineIntegrationTest` reads these two lines from the classpath and proves both paths.
- **Tests**: default test stack (`application-test.properties`) uses H2 with `spring.flyway.enabled=false` + `create-drop` for pure slices (`@WebMvcTest`), unit tests, and AOP/cache tests with mocked repositories. Integration tests that exercise real persistence/constraints extend `AbstractPostgresIntegrationTest` (Testcontainers `PostgreSQLContainer`, shared singleton), which overrides the datasource and **enables Flyway** so the schema comes from `V1`→`V15` exactly as in production.

To add a schema change: create a new `V{n}__description.sql` file. Never edit an already-applied migration (Flyway checksums will fail).

### Seed Data (catalog / reference rows)

Reference/catalog data is seeded by **Flyway only** — a single source of truth:

- **Flyway**: `countries` via `V2__seed_countries.sql`; all other reference domains (`status_types`/`statuses` for purchase + sales orders, `activity_processes`/`activity_events`, `measure_units`, `payment_methods`, and the default "Cliente General" customer) via `V3__seed_reference_data.sql`.
- **No ApplicationRunner seeding**: the previous `*/config/*Initializer.java` beans and `customer/config/CustomerSeedRunner.java` were removed.

V3 notes:
- Every insert is `INSERT … SELECT … WHERE NOT EXISTS`-guarded on a natural key (the customer is guarded on its fixed id `00000000-0000-0000-0000-000000000001`), so it applies idempotently under `baseline-on-migrate=true`.
- V3 also performs the legacy sales-order status rename (`Borrador`→`Draft`, `Enviada`→`Pending`, `Cerrada`→`Completed`, `Cancelada`→`Cancelled`, `Pendiente`→`Pending`, `Agregado`→`Added`, `Cancelado`→`Cancelled`) for both `SALES_ORDER` and `SALES_ORDER_ITEM`, deterministically, skipping when the target name already exists (never violating `UNIQUE(status_type_id, status_name)`).
- V3 runs on the PostgreSQL Testcontainers stack used by `AbstractPostgresIntegrationTest` subclasses (Flyway enabled). On the H2 stack (`spring.flyway.enabled=false`) it does not run; `SalesOrderIntegrationTest` keeps idempotent find-or-create seeding in `setUp()` so it works on both.

### Schema

Tables include: `companies`, `countries`, `addresses`, `company_countries`, `company_regions`, `company_zones`, `company_stores`, `store_areas`, `store_zones`, `store_locations`, `store_inventory_settings`, `suppliers`, `products`, `product_suppliers`, `activity_processes`, `activity_events`, `activity_logs`, `status_types`, `statuses`, `measure_units`, `payment_methods`, `purchase_orders`, `purchase_order_details`, `goods_receipts`, `goods_receipt_items`, `user_preferences`, `customers`, `product_variants`, `product_variant_store_stock`, `product_variant_locations`, `inventory_movements`, `promotions`, `shifts`, `sales_orders`, `sales_order_items`.

### Inventory and stock contract

Stock is per `(product_variant, company_store)` with a per-location breakdown, and both sides move
together:

- `product_variant_store_stock.stock` is the **sellable aggregate** — the number a sale validates
  against (the engine's first fail-closed check) and the one the per-store stock editor sets.
- `product_variant_locations.stock` is the balance of one variant in one store location (the level-4
  leaf of the store tree). A sale consumes it in priority order: the store's
  `store_inventory_settings.sales_location_id` first, then the remaining locations FIFO, spilling
  over when the priority location cannot cover the quantity.
- `inventory_movements` is the append-only ledger that explains every balance change. The direction
  lives in `MovementType`, so every quantity stays positive: `RECEIPT`, `SALE`, `SALE_REVERSAL`,
  `ADJUSTMENT_INCREASE`, `ADJUSTMENT_DECREASE`.
- **Invariant:** `product_variant_store_stock.stock = SUM(product_variant_locations.stock)` for every
  `(variant, store)`. Every writer moves both sides in one transaction — the receipt
  (`InventoryService.applyReceipt`), the sale and its reversal (`applySaleDeduction` /
  `applySaleReversal`), and the manual per-store edit (`applyStockAdjustment`) — so the invariant
  holds by construction. A sale is reversed by reading its `SALE` movements and crediting exactly
  the locations that gave, never by re-running the allocation. `V15__inventory_balance_reset.sql`
  cleared the divergence that predated the invariant.

### Key Columns

Most tables use `UUID` primary keys and `created_at`/`updated_at` timestamps, and soft-delete uses an
`enabled` boolean column. Exceptions the inventory model relies on: `inventory_movements` is
append-only — it has `occurred_at` and no `updated_at`, and no `enabled` — and
`store_inventory_settings` uses `company_store_id` as its assigned primary key.

---

## Docker

### Build & Deploy (single service, dev)

Desde `life-control-api/`:

```bash
# 1. Compilar JAR (sin tests para velocidad)
./gradlew bootJar --no-daemon -Pprofile=dev -x test

# 2. Rebuild imagen Docker (solo este servicio)
cd ../docker
docker compose -f docker-compose.yml -f docker-compose.override.yml \
  --env-file .env.dev build --no-cache lifecontrol-api

# 3. Redeploy contenedor
docker compose -f docker-compose.yml -f docker-compose.override.yml \
  --env-file .env.dev up -d lifecontrol-api

# 4. Verificar
docker compose -f docker-compose.yml -f docker-compose.override.yml \
  --env-file .env.dev ps lifecontrol-api
```

Para staging/prod, cambiar `.env.dev` por `.env.staging` o `.env.prod` y omitir `docker-compose.override.yml`.

### Build & Deploy (all services)

```bash
cd docker
./scripts/deploy.sh dev build      # compila JARs + Angular
./scripts/deploy.sh dev build-images  # buildea imágenes Docker
./scripts/deploy.sh dev restart       # stop + start todos los servicios
```

### Environment Variables

| Variable                          | Description              | Default                                    |
|-----------------------------------|--------------------------|--------------------------------------------|
| `SERVER_PORT`                     | HTTP port                | `8082`                                     |
| `DATABASE_URL`                    | JDBC URL                 | `jdbc:postgresql://lifecontrol-postgres:5432/lifecontrol` |
| `DATABASE_USERNAME`               | Pool role (ADR-0005): owns nothing, so every policy applies | `lifecontrol_app`                          |
| `DATABASE_PASSWORD`               | Pool credential, from the `lifecontrol_app_password` secret | (required)                                 |
| `FLYWAY_USERNAME`                 | Flyway's role (ADR-0005): owns every object | `lifecontrol_owner`                        |
| `FLYWAY_PASSWORD`                 | Flyway's credential, from the `lifecontrol_postgres_password` secret; never reaches the pool | (required) |
| `REDIS_HOST`                      | Redis host               | `localhost`                                |
| `REDIS_PORT`                      | Redis port               | `6379`                                     |
| `LOKI_URL`                        | Loki push URL            | `http://loki:3100/loki/api/v1/push`        |
| `KEYCLOAK_URI`                    | Keycloak realm URL (internal, for JWK fetch) | `http://lifecontrol-dev-keycloak:8080/realms/life-control-realm` |
| `KEYCLOAK_ISSUER`                 | JWT issuer (defaults to `KEYCLOAK_URI`) | `<KEYCLOAK_URI>`    |
| `KEYCLOAK_ISSUER_URI`             | Public Keycloak issuer used by the browser | `http://localhost:8181/realms/life-control-realm` |
| `KEYCLOAK_ALLOWED_ISSUERS`        | Comma-separated issuer allowlist (overrides the default) | `<KEYCLOAK_ISSUER_URI>,<KEYCLOAK_URI>` |
| `KEYCLOAK_ADMIN_SERVER_URL`       | Keycloak admin URL       | `http://lifecontrol-dev-keycloak:8080`     |
| `KEYCLOAK_ADMIN_CLIENT_SECRET`    | Admin client secret      | (required for admin ops)                   |

---

## Keycloak Role Setup

### Required Roles

Client roles (`life-control-client`) are provisioned idempotently by
`docker/scripts/keycloak-setup.sh`; realm roles must be created manually (`life-control-realm`):

**Client roles (provisioned by `keycloak-setup.sh`):**

- **`lc-admin`** — Full CRUD on all domains, activity log access, purchase order writes
- **`lc-company`** — Scoped company CRUD (filtered by `company_id` JWT claim)
- **`lc-company-read`** — Read-only GET access to companies, scoped by `company_id` JWT claim
- **`lc-company-country`** / **`lc-company-country-read`** — Company-country CRUD / read-only GET, scoped by `company_id` JWT claim
- **`lc-company-region`** / **`lc-company-region-read`** — Region CRUD / read-only GET, scoped by `company_id`
- **`lc-company-zone`** / **`lc-company-zone-read`** — Zone CRUD / read-only GET, scoped by `company_id`
- **`lc-company-store`** / **`lc-company-store-read`** — Store CRUD / read-only GET, scoped by `company_id`
- **`lc-receiving`** — Store-scoped reception (goods receipts): create + read. **Deployment dependencies: API-only until the frontend wires it, the role alone is not sufficient, and the gateway route is provisioned separately — see the warnings below.**
- **`lc-country`**, **`lc-status`**, **`lc-status-type`**, **`lc-payment-method`**, **`lc-measure-unit`**, **`lc-currency`** — write access to catalog domains (reads require any authenticated user)
- **`lc-product-supplier`** — Supplier CRUD and product-supplier assignment endpoints
- **`lc-sales`** — Sales domain: customers, sales orders, purchase orders, shifts, promotions, product variants

> **Deployment dependency — `lc-receiving` alone is not sufficient.** `lc-receiving` is a
> store-scoped role. `CurrentUserContext#verifyCompanyStoreAccess` verifies the claim path up to
> the broadest role granted, so for a principal holding **only** `lc-receiving` (or only
> `lc-company-store` / `lc-company-store-read`) the full hierarchy of **claims** is verified —
> `company_id` → `company_country_id` → `company_region_id` → `company_zone_id` →
> `company_store_id`. The parent levels are verified against claims, never against the parent
> roles (`verifyLevel` never consults roles), so the operator must ensure those five claims reach
> the token through the same mechanism the existing store roles (`lc-company-store` /
> `lc-company-store-read`) already rely on. Granting the role
> without the claims yields `403 Forbidden`, not access — the role is necessary but not
> sufficient.
>
> **API-only until the frontend slice wires it.** The Angular client does not know this role yet:
> `life-control-app-angular/src/core/security/roles.ts` has no `LC_RECEIVING`, and the receipts
> route is currently admin-gated. Granting `lc-receiving` in Keycloak therefore does not, on its
> own, surface any reception UI to a non-admin user — the role is API-only until the frontend
> slice wires it.
>
> **Gateway route is provisioned separately.** `/api/goods-receipts/**` must be routed explicitly
> by the API gateway. A deployment that fronts the API with the gateway cannot reach those
> endpoints — role and backend endpoint notwithstanding — until that route exists.
>
> **Not verifiable from this repository:** the `company_*` claims are not provisioned by any file
> in this tree (no claim mapper, protocol mapper or group-to-claim configuration is versioned
> here), so the claim-mapping side of this dependency must be confirmed against the Keycloak
> realm configuration.

**Realm roles (manual):**

- **`admin`** — Users-admin endpoints (role/user management). It is the only realm role this
  repository still relies on, and the only one `keycloak-setup.sh` provisions. The legacy realm
  roles `life-control-admin` and `life-control-country` are retired: the API accepts no authority
  derived from them, so a token carrying one grants nothing.

### Company Groups (Auto-Created)

When a company is created, a `company-<sanitized-name>` group is auto-created in Keycloak via `KeycloakGroupEventListener`. The group carries the company's UUID as an attribute.

### How It Works

1. Keycloak issues JWT with `realm_access.roles` and `company_id` claim
2. `JwtDecoderConfig` → `JwtAuthenticationConverter` maps roles to `ROLE_<name>` authorities
3. `SecurityConfig` enforces endpoint-level rules
4. `@PreAuthorize` on controllers checks specific roles
5. `CurrentUserContext` extracts `company_id` for scoped access
6. Users-admin endpoints require `ROLE_admin`

---

## SDD (Spec-Driven Development)

This project uses SDD for structured feature development. SDD artifacts live in `life-control-api/sdd/<change-name>/` (OpenSpec mode).

### Existing Changes

| Change              | Status     |
|---------------------|------------|
| `company-zones-backend` | (in progress) |

See `AGENTS.md` (root) for the skill registry and the SDD workflow. Component conventions and
security gates for changes to this API live in
[`project-conventions/references/api.md`](../.agents/skills/project-conventions/references/api.md).
