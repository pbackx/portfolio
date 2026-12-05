package name.abuchen.portfolio.model;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import name.abuchen.portfolio.model.Classification.Assignment;
import name.abuchen.portfolio.util.ColorConversion;

/**
 * Synchronizes a {@link Taxonomy} configured for equal-weight single-stock
 * rebalancing so that each matched {@link Security} has a dedicated child
 * {@link Classification} under the taxonomy root and child weights sum to
 * exactly {@link Classification#ONE_HUNDRED_PERCENT}.
 */
public final class EqualWeightTaxonomySynchronizer
{
    public record SyncResult(boolean changed, int matchedCount, int addedCount, int removedCount)
    {
    }

    private static final float INITIAL_HUE = 210f;
    private static final float INITIAL_SATURATION = 0.55f;
    private static final float INITIAL_BRIGHTNESS = 0.82f;

    private EqualWeightTaxonomySynchronizer()
    {
    }

    public static List<AttributeType> getBooleanSecurityAttributes(Client client)
    {
        Objects.requireNonNull(client);

        return client.getSettings().getAttributeTypes() //
                        .filter(t -> t.supports(Security.class) && t.getType() == Boolean.class) //
                        .toList();
    }

    public static List<Security> findMatchingSecurities(Client client, String filterAttributeUuid,
                    boolean onlyHeldShares)
    {
        return findMatchingSecurities(client, filterAttributeUuid, onlyHeldShares, LocalDate.now());
    }

    public static List<Security> findMatchingSecurities(Client client, String filterAttributeUuid,
                    boolean onlyHeldShares, LocalDate asOfDate)
    {
        Objects.requireNonNull(client);

        AttributeType filterAttribute = null;
        if (filterAttributeUuid != null && !filterAttributeUuid.isBlank())
        {
            filterAttribute = getBooleanSecurityAttributes(client).stream() //
                            .filter(t -> filterAttributeUuid.equals(t.getId())) //
                            .findFirst() //
                            .orElse(null);

            if (filterAttribute == null)
                return Collections.emptyList();
        }

        Map<Security, Long> heldShares = onlyHeldShares ? calculateHeldShares(client, asOfDate)
                        : Collections.emptyMap();

        List<Security> matched = new ArrayList<>();
        for (Security security : client.getSecurities())
        {
            if (security.isRetired() || security.getCurrencyCode() == null)
                continue;

            if (filterAttribute != null && !Boolean.TRUE.equals(security.getAttributes().get(filterAttribute)))
                continue;

            if (onlyHeldShares && heldShares.getOrDefault(security, 0L) <= 0L)
                continue;

            matched.add(security);
        }

        matched.sort(new Security.ByName());
        return matched;
    }

    public static SyncResult synchronize(Client client, Taxonomy taxonomy)
    {
        return synchronize(client, taxonomy, LocalDate.now());
    }

    public static SyncResult synchronize(Client client, Taxonomy taxonomy, LocalDate asOfDate)
    {
        Objects.requireNonNull(client);
        Objects.requireNonNull(taxonomy);

        Classification root = taxonomy.getRoot();
        if (root == null)
            throw new IllegalArgumentException("Taxonomy root node must not be null"); //$NON-NLS-1$

        boolean changed = false;

        if (root.getWeight() != Classification.ONE_HUNDRED_PERCENT)
        {
            root.setWeight(Classification.ONE_HUNDRED_PERCENT);
            changed = true;
        }

        if (!root.getAssignments().isEmpty())
        {
            root.clearAssignments();
            changed = true;
        }

        List<Security> matchedSecurities = findMatchingSecurities(client, taxonomy.getEqualWeightFilterAttributeUuid(),
                        taxonomy.isEqualWeightOnlyHeldShares(), asOfDate);
        Set<Security> matchedSet = new LinkedHashSet<>(matchedSecurities);

        List<Classification> previousChildren = new ArrayList<>(root.getChildren());
        boolean wasEmpty = previousChildren.isEmpty();

        List<Classification> sortedExisting = new ArrayList<>(previousChildren);
        sortedExisting.sort(Comparator.comparingInt(Classification::getRank));

        Map<Security, Classification> reusableBySecurity = new LinkedHashMap<>();
        int removedCount = 0;

        for (Classification child : sortedExisting)
        {
            Security singleSecurity = extractSingleSecurity(child);
            if (singleSecurity != null && matchedSet.contains(singleSecurity)
                            && !reusableBySecurity.containsKey(singleSecurity))
            {
                reusableBySecurity.put(singleSecurity, child);
            }
            else
            {
                removedCount++;
            }
        }

        List<Classification> finalChildren = new ArrayList<>(matchedSecurities.size());
        finalChildren.addAll(reusableBySecurity.values());

        int addedCount = 0;
        int totalCount = matchedSecurities.size();

        for (Security security : matchedSecurities)
        {
            if (reusableBySecurity.containsKey(security))
                continue;

            String color = null;
            if (wasEmpty && totalCount > 0)
            {
                float hue = (INITIAL_HUE + (360f / totalCount) * finalChildren.size()) % 360f;
                color = ColorConversion.toHex(hue, INITIAL_SATURATION, INITIAL_BRIGHTNESS);
            }

            Classification created = new Classification(root, UUID.randomUUID().toString(), security.getName(), color);
            created.addAssignment(new Assignment(security, Classification.ONE_HUNDRED_PERCENT));
            finalChildren.add(created);
            addedCount++;
        }

        if (addedCount > 0 || removedCount > 0 || !previousChildren.equals(finalChildren))
            changed = true;

        if (totalCount > 0)
        {
            int baseWeight = Classification.ONE_HUNDRED_PERCENT / totalCount;
            int remainder = Classification.ONE_HUNDRED_PERCENT % totalCount;

            for (int ii = 0; ii < totalCount; ii++)
            {
                Classification child = finalChildren.get(ii);
                Assignment assignment = child.getAssignments().get(0);
                Security security = (Security) assignment.getInvestmentVehicle();

                String expectedName = security.getName() != null ? security.getName() : ""; //$NON-NLS-1$
                if (!Objects.equals(child.getName(), expectedName))
                {
                    child.setName(expectedName);
                    changed = true;
                }

                if (assignment.getWeight() != Classification.ONE_HUNDRED_PERCENT)
                {
                    assignment.setWeight(Classification.ONE_HUNDRED_PERCENT);
                    changed = true;
                }

                int targetWeight = baseWeight + (ii < remainder ? 1 : 0);
                if (child.getWeight() != targetWeight)
                {
                    child.setWeight(targetWeight);
                    changed = true;
                }

                if (child.getRank() != ii)
                {
                    child.setRank(ii);
                    changed = true;
                }
            }
        }

        if (changed)
        {
            root.getChildren().clear();
            root.getChildren().addAll(finalChildren);
        }

        return new SyncResult(changed, totalCount, addedCount, removedCount);
    }

    private static Security extractSingleSecurity(Classification classification)
    {
        if (!classification.getChildren().isEmpty() || classification.getAssignments().size() != 1)
            return null;

        InvestmentVehicle vehicle = classification.getAssignments().get(0).getInvestmentVehicle();
        return vehicle instanceof Security security ? security : null;
    }

    private static Map<Security, Long> calculateHeldShares(Client client, LocalDate asOfDate)
    {
        Map<Security, Long> sharesBySecurity = new HashMap<>();

        for (Portfolio portfolio : client.getPortfolios())
        {
            for (PortfolioTransaction tx : portfolio.getTransactions())
            {
                if (asOfDate != null && tx.getDateTime().toLocalDate().isAfter(asOfDate))
                    continue;

                Security security = tx.getSecurity();
                if (security == null)
                    continue;

                long delta = tx.getType().isPurchase() ? tx.getShares() : -tx.getShares();
                sharesBySecurity.merge(security, delta, Long::sum);
            }
        }

        return sharesBySecurity;
    }
}
