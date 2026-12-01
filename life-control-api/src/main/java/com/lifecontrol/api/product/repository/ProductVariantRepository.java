package com.lifecontrol.api.product.repository;

import com.lifecontrol.api.measureunit.model.MeasureUnitType;
import com.lifecontrol.api.product.dto.LineArticleView;
import com.lifecontrol.api.product.dto.ProductVariantResponse;
import com.lifecontrol.api.product.dto.ProductVariantSearchResponse;
import com.lifecontrol.api.product.model.ProductVariant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/**
 * Reads and writes of the GLOBAL variant definition.
 *
 * <p>Every store-scoped concern moved to {@code ProductVariantStoreStockRepository}: this interface
 * no longer carries {@code company_store_id}, so the derived finders that filtered by store were
 * replaced by explicit {@code @Query} joins onto {@code product_variant_store_stock} (the cost price),
 * {@code variant_listing} (the price) and — since T5b of {@code odd/tasks/inventory-ledger.md} —
 * {@code stock_position} (the quantity, ADR-0001 decision 2's projection), each attached independently so a
 * variant that has one and not the others is still a row of the answer (ADR-0006 decision 6). The
 * pessimistic lock on a variant also moved, because the serialization point for stock and pricing is
 * now the per-store row ({@code ProductVariantStoreStockRepository#findByProductVariantIdAndCompanyStoreIdForUpdate}).</p>
 */
@Repository
public interface ProductVariantRepository extends JpaRepository<ProductVariant, UUID> {

    List<ProductVariant> findByProductId(UUID productId);

    Page<ProductVariant> findByProductIdAndEnabledTrueOrderByCreatedAtDesc(UUID productId, Pageable pageable);

    /**
     * Unfiltered definition list, used by the opt-in {@code includeDisabled} read of the global
     * branch. The store-scoped and search projections must keep their {@code enabled = true} filter:
     * this finder exists only so a soft-deleted definition can be re-enabled from the admin UI.
     */
    Page<ProductVariant> findByProductIdOrderByCreatedAtDesc(UUID productId, Pageable pageable);

    /**
     * Definition lookup scoped to its owning product <b>and</b> its company, enabled only, for the
     * purchase-order path.
     *
     * <p>All three predicates are load-bearing and none of them implies another. The product says the
     * line names a variant of the product it also names; the company says the pair belongs to the
     * tenant that owns the order's store — nothing else does, because the order's store and the
     * line's catalog row are joined by no constraint at all; and {@code enabled} keeps a
     * soft-deleted definition unsellable. Dropping the company is what allowed a line to name
     * another tenant's variant while passing every other check.</p>
     *
     * <p>The company is required to be the store's, not the product's: {@code V40}'s composite
     * foreign keys already tie a variant to its own product's company, so asking with the product's
     * company would restate the schema and answer nothing about the order.</p>
     */
    Optional<ProductVariant> findByIdAndProductIdAndCompanyIdAndEnabledTrue(UUID id, UUID productId, UUID companyId);

    // ─── Duplicate gates (D2 barcode, D3 product+variant name) ────────────

    /**
     * Whether the barcode is already taken <b>inside one company</b>.
     *
     * <p>The variant belongs to a company (V39), and two tenants are separate businesses that
     * legitimately sell the same barcode, so the key that gates the write is
     * {@code (company_id, bar_code)} — derived here from the column, exactly like
     * {@code ProductRepository#existsBySkuAndCompanyId} does for the product SKU.</p>
     *
     * <p>Since {@code V40} the database carries the same key and {@code V56} made it partial —
     * {@code uq_variant_bar_code} on {@code (company_id, bar_code) WHERE bar_code IS NOT NULL}, which
     * replaced the full constraint V40 added over V14's global one — so this finder and the index agree, and
     * a cross-company repeat is accepted by both. The pair is deliberate: the finder answers 409 with the
     * offending value, and the index is what a writer bypassing this API runs into. A variant with no
     * barcode is outside both: the predicate leaves those rows unindexed, so an absent barcode here can
     * never be a conflict.</p>
     */
    boolean existsByBarCodeAndCompanyId(String barCode, UUID companyId);

    /**
     * The update half of {@link #existsByBarCodeAndCompanyId(String, UUID)}: the same key, excluding
     * the variant being written so it cannot conflict with itself.
     */
    boolean existsByBarCodeAndCompanyIdAndIdNot(String barCode, UUID companyId, UUID id);

    boolean existsByProductIdAndVariantName(UUID productId, String variantName);

    boolean existsByProductIdAndVariantNameAndIdNot(UUID productId, String variantName, UUID id);

    /**
     * How many <b>live</b> variants a product has, which is the count C1's delete guard reads.
     *
     * <p>{@code enabled = true} and not "every row": a variant is soft-deleted, so the disabled rows still
     * exist and counting them would let a product end up with zero sellable variants while the guard reported
     * a non-empty family. The guard ({@code ProductVariantService#deleteVariant}) asks this question and no
     * other, so the number it refuses on and the number the invariant is audited with have one shape.</p>
     */
    long countByProductIdAndEnabledTrue(UUID productId);

    /**
     * Whether the definition exists, is still sellable <b>and</b> belongs to {@code companyId}.
     *
     * <p>The sales path must use this rather than {@code existsById}: the split removed
     * {@code ProductVariantRepository#findByIdForUpdate}, whose query filtered {@code enabled = true},
     * so a soft-deleted variant silently became sellable again. And it must ask for a company: an
     * existence question by bare id — no product, no store, no company — is the weakest check this
     * repository can answer, and it accepts another tenant's variant as readily as its own. The
     * company here is the one that owns the order's store.</p>
     */
    boolean existsByIdAndCompanyIdAndEnabledTrue(UUID id, UUID companyId);

    /**
     * Definition lookup scoped to its company, enabled only, for the inventory engine.
     *
     * <p>The receipt and the sale deduction receive nothing but a variant id and a store id, so a
     * bare {@code findById} would let either of them move the stock of a variant that belongs to a
     * different tenant than the store does. The company is the one the store derives, and it is read
     * before the per-store lock: refusing after the lock would already be holding a row it should
     * never have touched.</p>
     */
    Optional<ProductVariant> findByIdAndCompanyIdAndEnabledTrue(UUID id, UUID companyId);

    /**
     * The fiscal code the product of a variant declares — what a sales line copies when it is written (S1, S2 of
     * {@code odd/tasks/product-tax-code.md}).
     *
     * <p><b>Why a projection and not two loads.</b> A line has a variant id and nothing else, so the code lives
     * two hops away ({@code product_variants.product_id} &rarr; {@code products.tax_code}). Loading the variant and
     * then its product would be two statements and two entities the sale never otherwise touches; the write path
     * needs one string.</p>
     *
     * <p><b>Why the empty answer is the caller's to interpret.</b> {@code products.tax_code} is {@code NOT NULL}
     * since {@code V89}, so a join that finds nothing means the variant is not there — or not visible under the
     * caller's tenant, because {@code products} is policy-armed ({@code ENABLE} + {@code FORCE}) and
     * {@code product_variants} carries the same {@code company_id}. It never means "a product with no code".</p>
     *
     * @param variantId the variant the sold line names
     * @return the product's code, or empty when no such variant is readable
     */
    @Query("""
            SELECT p.taxCode
            FROM ProductVariant pv
            JOIN Product p ON p.id = pv.productId
            WHERE pv.id = :variantId
            """)
    Optional<String> findProductTaxCodeByVariantId(@Param("variantId") UUID variantId);

    /**
     * The article a sales line states when it is written: the code every line copies with its rate, the two names a
     * reprint reads, and the short name and variant mode the ticket's label is composed from.
     *
     * <p><b>Why one statement.</b> The line writers already run one query per line to resolve the tax code
     * ({@link #findProductTaxCodeByVariantId}), and this projection answers that same question once, with the three
     * extra columns attached. Two queries would be a second round trip for a row the caller is about to insert.</p>
     *
     * <p><b>Why not a join on read instead.</b> The values are copied onto the line ({@code V81}, {@code V115})
     * because a rename in the catalog must not restate a closed document, and because the item mapper runs per row:
     * resolving the article there would pay one statement per line of every order read.</p>
     *
     * <p>{@code products} is policy-armed ({@code ENABLE} + {@code FORCE}), so an empty answer is not "a product
     * with no name": it is a variant this tenant cannot see, which the caller answers as a 404 — the same reading
     * {@link #findProductTaxCodeByVariantId} documents.</p>
     */
    @Query("""
            SELECT new com.lifecontrol.api.product.dto.LineArticleView(
                p.taxCode, p.name, p.shortName, pv.variantName, p.variantMode)
            FROM ProductVariant pv
            JOIN Product p ON p.id = pv.productId
            WHERE pv.id = :variantId
            """)
    Optional<LineArticleView> findLineArticleByVariantId(@Param("variantId") UUID variantId);

    // ─── Measure-unit type coherence (D4) ─────────────────────────────────

    /**
     * The distinct {@code unit_type}s already in use by the measure units of a product's variants,
     * used by the coherence guard of decision D4: a product cannot mix {@code PRODUCT} and {@code
     * SERVICE} units across its variants. Variants without a unit contribute nothing, because the
     * join onto {@code measure_units} drops a {@code NULL} foreign key — the query is unchanged by
     * {@code V55}, which simply leaves no row in that state once its report has been paid off.
     */
    @Query("""
            SELECT DISTINCT mu.unitType
            FROM ProductVariant pv
            JOIN MeasureUnit mu ON mu.id = pv.measureUnitId
            WHERE pv.productId = :productId
            """)
    List<MeasureUnitType> findUsedMeasureUnitTypesByProductId(@Param("productId") UUID productId);

    /**
     * Same read as {@link #findUsedMeasureUnitTypesByProductId(UUID)}, excluding one variant. The
     * update path uses it so the unit the variant already holds is not counted as somebody else's
     * and cannot reject itself. It is a second query instead of one with a nullable bind parameter:
     * PostgreSQL cannot infer the type of a bare {@code :excludedVariantId IS NULL} predicate.
     */
    @Query("""
            SELECT DISTINCT mu.unitType
            FROM ProductVariant pv
            JOIN MeasureUnit mu ON mu.id = pv.measureUnitId
            WHERE pv.productId = :productId
              AND pv.id <> :excludedVariantId
            """)
    List<MeasureUnitType> findUsedMeasureUnitTypesByProductIdExcludingVariantId(
            @Param("productId") UUID productId, @Param("excludedVariantId") UUID excludedVariantId);

    // ─── Store-scoped projections ─────────────────────────────────────────

    /**
     * Lists a product's enabled variants narrowed to one store, projecting the store prices and
     * stock into {@link ProductVariantResponse}. The constructor argument order matches the record
     * exactly; {@code sku} is the PRODUCT sku because the variant sku no longer exists (D2).
     *
     * <p>The company is a <b>predicate</b> on the joined product, not something the caller is trusted
     * to have checked: the store in the query string is only authorizing, and the rows the store join
     * reaches are rows of whatever tenant wrote them. The company passed here is the one the store
     * itself belongs to, so a store of another tenant cannot be used to read this product's variants.</p>
     *
     * <p><b>Two independent {@code LEFT JOIN}s, and that is the whole of ADR-0006 migration step 5</b>.
     * Until this slice both reads
     * {@code INNER JOIN}ed {@code product_variant_store_stock}, one row holding the price <em>and</em> the
     * position, and the two states decision 6's table separates were lost in different ways: a
     * <b>price with no position</b> had no store row at all and was therefore invisible, and a
     * <b>position with no price</b> was returned but with nothing in the projection to tell it apart from a
     * row nobody had priced yet. The join now attaches the listing (the price, decision 5) and the store row
     * (the position, which stays here until ADR-0001's ledger) separately, so all four rows of that table are
     * representable: neither join finding a row is the exclusion below (the store carries the variant with
     * no unit at all), listing with no position is a priced row with a {@code null} {@code stock}, position
     * with no listing is the <b>stock without price</b> row — returned, and now <b>flagged</b> — and both is
     * the sellable one. Measured on this slice's own suite: with the pre-slice query the listing-only
     * variant was absent from both the page and the search, and the stock-only one came back with
     * {@code listed = null}.</p>
     *
     * <p>{@code COALESCE} and not {@code pvss.companyStoreId}: a listing-only row still names the store —
     * its listing does — and a response that reported {@code companyStoreId = null} for a store-scoped
     * read would be the one field a client could not tell apart from "not scoped to a store".</p>
     *
     * <p><b>{@code stock} is the ledger's projection since T5b</b> ({@code stock_position}, ADR-0001 decision 2):
     * the third {@code LEFT JOIN} attaches it independently of the other two, so the four states are read from
     * three independent sources instead of one row that had to hold them all. {@code costPrice} stays on the
     * store row — cost is not quantity, and ADR-0001 retires only the {@code stock} column. The consequence for
     * the response is stated where a client reads it, on {@code ProductVariantResponse#stock()}: {@code null}
     * now means "the ledger holds no position for this variant in this store". A position alone also makes the
     * row visible ({@code sp.quantity IS NOT NULL} in the predicate below), which is decision 5's shape — a
     * receipt into a store that never stocked the variant creates the projection — and is what keeps the row
     * answerable once the legacy membership row stops being written (T5c).
     *
     * <p><b>{@code averageCost} is a fourth independent {@code LEFT JOIN}, and it is the ledger's number, not a
     * second column beside the cost</b> ({@code odd/tasks/purchase-cost-into-inventory.md}, S6 as it is actually
     * satisfiable): {@code stock_valuation.avg_unit_cost} is the weighted moving average {@code V61} derives from
     * the inbound movements and their allocations, so it is joined here exactly like the position and with the
     * same meaning when absent — the store never moved this key, so no cost was ever observed. Nothing joins it to
     * the row's visibility: a price with no valuation is still a row, and the field is simply {@code null}.
     *
     * <p><b>The listing contributes no flag.</b> {@code variant_listing} carries a price and nothing else:
     * issue #777 decided the per-store availability toggle is out of scope, and {@code V79} dropped the
     * {@code enabled} column that had no writer, so the field this projection carries is
     * {@code case when l.id is null then false else true} — "is there a listing here" — which is exactly
     * the question ADR-0006 decision 6 asks. There is no second answer left to disagree with it.</p>
     */
    @Query("""
            SELECT new com.lifecontrol.api.product.dto.ProductVariantResponse(
                pv.id, pv.productId, COALESCE(pvss.companyStoreId, l.companyStoreId), pv.barCode, p.sku,
                pv.variantName, l.listPrice, pvss.costPrice, sp.quantity, pv.enabled,
                pv.createdAt, pv.updatedAt, pv.measureUnitId, pv.attributes,
                CASE WHEN l.id IS NULL THEN FALSE ELSE TRUE END, sv.avgUnitCost)
            FROM ProductVariant pv
            JOIN Product p ON p.id = pv.productId
            LEFT JOIN ProductVariantStoreStock pvss
                   ON pvss.productVariantId = pv.id AND pvss.companyStoreId = :storeId
            LEFT JOIN VariantListing l
                   ON l.productVariantId = pv.id AND l.companyStoreId = :storeId
            LEFT JOIN StockPosition sp
                   ON sp.productVariantId = pv.id AND sp.companyStoreId = :storeId
            LEFT JOIN StockValuation sv
                   ON sv.productVariantId = pv.id AND sv.companyStoreId = :storeId
            WHERE pv.productId = :productId
              AND p.company.id = :companyId
              AND pv.enabled = true
              AND (pvss.id IS NOT NULL OR l.id IS NOT NULL OR sp.quantity IS NOT NULL)
            ORDER BY pv.createdAt DESC
            """)
    Page<ProductVariantResponse> findStoreScopedByProductIdAndStoreId(
            @Param("companyId") UUID companyId,
            @Param("productId") UUID productId,
            @Param("storeId") UUID storeId,
            Pageable pageable);

    /**
     * Searches the variants of one store by barcode, product sku, variant name or product name,
     * projecting the store prices and stock into {@link ProductVariantSearchResponse}. The
     * constructor argument order matches the record exactly.
     *
     * <p>The company is the tenant that owns the queried store, and it is a <b>predicate</b>: the store
     * grant answers who may read the store, never which tenant the rows joined onto it belong to, and
     * the store join reaches whichever variant a per-store row names. A post-filter would be the same
     * rule written where the leak already happened, so it is written here, in the query.</p>
     *
     * <p>The two independent {@code LEFT JOIN}s are the same change as the list's and the same
     * requirement (ADR-0006 migration step 5): the
     * search is where the POS finds an article, so the two states have to be readable here too — a variant
     * that holds stock and no listing <b>returned and flagged</b> rather than indistinguishable, and a
     * listing with no position returned at all instead of dropped by the {@code INNER JOIN}. The structure,
     * the {@code COALESCE} on the store and the reason the listing contributes no flag are documented on
     * {@link #findStoreScopedByProductIdAndStoreId(UUID, UUID, UUID, Pageable)} — including the third
     * {@code LEFT JOIN} since T5b, which is the one that makes {@code stock} the ledger's projection
     * ({@code stock_position}) instead of the store row's retired column.</p>
     */
    @Query("""
            SELECT new com.lifecontrol.api.product.dto.ProductVariantSearchResponse(
                pv.id, pv.productId, COALESCE(pvss.companyStoreId, l.companyStoreId), pv.barCode, p.sku,
                pv.variantName, l.listPrice, pvss.costPrice, sp.quantity, pv.enabled,
                p.name, p.sku, pv.createdAt, pv.updatedAt,
                CASE WHEN l.id IS NULL THEN FALSE ELSE TRUE END, sv.avgUnitCost)
            FROM ProductVariant pv
            JOIN Product p ON p.id = pv.productId
            LEFT JOIN ProductVariantStoreStock pvss
                   ON pvss.productVariantId = pv.id AND pvss.companyStoreId = :storeId
            LEFT JOIN VariantListing l
                   ON l.productVariantId = pv.id AND l.companyStoreId = :storeId
            LEFT JOIN StockPosition sp
                   ON sp.productVariantId = pv.id AND sp.companyStoreId = :storeId
            LEFT JOIN StockValuation sv
                   ON sv.productVariantId = pv.id AND sv.companyStoreId = :storeId
            WHERE (pv.barCode = :query
               OR p.sku = :query
               OR LOWER(pv.variantName) LIKE LOWER(CONCAT('%', :query, '%'))
               OR LOWER(p.name) LIKE LOWER(CONCAT('%', :query, '%'))
               OR LOWER(COALESCE(pv.barCode, '')) LIKE LOWER(CONCAT('%', :query, '%'))
               OR LOWER(COALESCE(p.sku, '')) LIKE LOWER(CONCAT('%', :query, '%')))
            AND p.company.id = :companyId
            AND pv.enabled = true
            AND (pvss.id IS NOT NULL OR l.id IS NOT NULL OR sp.quantity IS NOT NULL)
            ORDER BY pv.variantName
            """)
    Page<ProductVariantSearchResponse> searchByQuery(
            @Param("companyId") UUID companyId,
            @Param("query") String query,
            @Param("storeId") UUID storeId,
            Pageable pageable);
}
