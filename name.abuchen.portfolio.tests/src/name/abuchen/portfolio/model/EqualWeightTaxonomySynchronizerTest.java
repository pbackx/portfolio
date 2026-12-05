package name.abuchen.portfolio.model;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.CoreMatchers.notNullValue;
import static org.hamcrest.CoreMatchers.nullValue;
import static org.hamcrest.MatcherAssert.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.eclipse.core.runtime.NullProgressMonitor;
import org.junit.Test;

import name.abuchen.portfolio.model.AttributeType.StringConverter;
import name.abuchen.portfolio.model.Classification.Assignment;
import name.abuchen.portfolio.model.EqualWeightTaxonomySynchronizer.SyncResult;
import name.abuchen.portfolio.model.PortfolioTransaction.Type;
import name.abuchen.portfolio.money.CurrencyUnit;
import name.abuchen.portfolio.money.Values;

@SuppressWarnings("nls")
public class EqualWeightTaxonomySynchronizerTest
{
    private static AttributeType addBooleanSecurityAttribute(Client client, String id, String name, String columnLabel)
    {
        AttributeType attr = new AttributeType(id);
        attr.setName(name);
        attr.setColumnLabel(columnLabel);
        attr.setTarget(Security.class);
        attr.setType(Boolean.class);
        attr.setConverter(AttributeFieldType.BOOLEAN.getConverterClass());
        client.getSettings().addAttributeType(attr);
        return attr;
    }

    private static Security addSecurity(Client client, String name)
    {
        Security security = new Security(name, CurrencyUnit.EUR);
        client.addSecurity(security);
        return security;
    }

    private static Taxonomy createEqualWeightTaxonomy(String name, String filterAttributeUuid, boolean onlyHeldShares)
    {
        Taxonomy taxonomy = new Taxonomy(name);
        taxonomy.setRootNode(new Classification(UUID.randomUUID().toString(), name));
        taxonomy.configureEqualWeightRebalancing(filterAttributeUuid, onlyHeldShares);
        return taxonomy;
    }

    private static void addTransaction(Portfolio portfolio, LocalDate date, Type type, Security security, double shares)
    {
        portfolio.addTransaction(new PortfolioTransaction(date.atStartOfDay(), CurrencyUnit.EUR,
                        Values.Amount.factorize(1000), security, Values.Share.factorize(shares), type, 0, 0));
    }

    @Test
    public void testBooleanAttributeFilteringExcludesUncheckedRetiredAndIndexSecurities()
    {
        Client client = new Client();
        AttributeType coreAttr = addBooleanSecurityAttribute(client, "attr-core", "Core Holdings", "Core");

        AttributeType textAttr = new AttributeType("attr-sector");
        textAttr.setName("Sector");
        textAttr.setTarget(Security.class);
        textAttr.setType(String.class);
        textAttr.setConverter(StringConverter.class);
        client.getSettings().addAttributeType(textAttr);

        AttributeType accountBoolAttr = new AttributeType("attr-acc-bool");
        accountBoolAttr.setName("Account Flag");
        accountBoolAttr.setTarget(Account.class);
        accountBoolAttr.setType(Boolean.class);
        accountBoolAttr.setConverter(AttributeFieldType.BOOLEAN.getConverterClass());
        client.getSettings().addAttributeType(accountBoolAttr);

        List<AttributeType> booleanSecurityAttrs = EqualWeightTaxonomySynchronizer.getBooleanSecurityAttributes(client);
        assertThat(booleanSecurityAttrs.size(), is(1));
        assertThat(booleanSecurityAttrs.get(0).getId(), is("attr-core"));

        Security alpha = addSecurity(client, "Alpha Corp");
        alpha.getAttributes().put(coreAttr, Boolean.TRUE);

        Security beta = addSecurity(client, "Beta Corp");
        beta.getAttributes().put(coreAttr, Boolean.FALSE);

        Security gammaUnset = addSecurity(client, "Gamma Corp");
        assertThat(gammaUnset.getAttributes().get(coreAttr), is(nullValue()));

        Security retiredCore = addSecurity(client, "Retired Corp");
        retiredCore.getAttributes().put(coreAttr, Boolean.TRUE);
        retiredCore.setRetired(true);

        Security benchmarkIndex = new Security("Benchmark Index", null);
        benchmarkIndex.getAttributes().put(coreAttr, Boolean.TRUE);
        client.addSecurity(benchmarkIndex);

        Security delta = addSecurity(client, "Delta Corp");
        delta.getAttributes().put(coreAttr, Boolean.TRUE);

        Taxonomy taxonomy = createEqualWeightTaxonomy("Core Rebalancing", coreAttr.getId(), false);
        SyncResult result = EqualWeightTaxonomySynchronizer.synchronize(client, taxonomy, LocalDate.of(2026, 12, 1));

        assertThat(result.changed(), is(true));
        assertThat(result.matchedCount(), is(2));
        assertThat(result.addedCount(), is(2));
        assertThat(result.removedCount(), is(0));

        List<Classification> children = taxonomy.getRoot().getChildren();
        assertThat(children.size(), is(2));
        assertThat(children.get(0).getName(), is("Alpha Corp"));
        assertThat(children.get(0).getWeight(), is(5000));
        assertThat(children.get(1).getName(), is("Delta Corp"));
        assertThat(children.get(1).getWeight(), is(5000));
        assertThat(taxonomy.getRoot().getChildrenWeight(), is(Classification.ONE_HUNDRED_PERCENT));
    }

    @Test
    public void testMissingFilterAttributeMatchesNoSecurities()
    {
        Client client = new Client();
        addSecurity(client, "Alpha Corp");

        Taxonomy taxonomy = createEqualWeightTaxonomy("Missing Attribute", "non-existent-uuid", false);
        SyncResult result = EqualWeightTaxonomySynchronizer.synchronize(client, taxonomy);

        assertThat(result.matchedCount(), is(0));
        assertThat(taxonomy.getRoot().getChildren().isEmpty(), is(true));
    }

    @Test
    public void testOnlyHeldSharesAcrossMultiplePortfoliosAndTransactionTypes()
    {
        Client client = new Client();
        Portfolio p1 = new Portfolio("Broker A");
        Portfolio p2 = new Portfolio("Broker B");
        client.addPortfolio(p1);
        client.addPortfolio(p2);

        Security heldPartialSell = addSecurity(client, "Stock A");
        Security exitedFully = addSecurity(client, "Stock B");
        Security transferred = addSecurity(client, "Stock C");
        Security deliveredOut = addSecurity(client, "Stock D");
        Security futureBuy = addSecurity(client, "Stock E");
        addSecurity(client, "Watchlist Only");

        LocalDate asOf = LocalDate.of(2026, 12, 1);

        // Stock A: buy 10 in P1, sell 4 in P1 -> 6 shares held (> 0)
        addTransaction(p1, asOf.minusDays(10), Type.BUY, heldPartialSell, 10);
        addTransaction(p1, asOf.minusDays(2), Type.SELL, heldPartialSell, 4);

        // Stock B: buy 5 in P1, buy 5 in P2, sell 10 across P1 & P2 -> 0 shares
        addTransaction(p1, asOf.minusDays(20), Type.BUY, exitedFully, 5);
        addTransaction(p2, asOf.minusDays(15), Type.BUY, exitedFully, 5);
        addTransaction(p1, asOf.minusDays(5), Type.SELL, exitedFully, 5);
        addTransaction(p2, asOf.minusDays(1), Type.SELL, exitedFully, 5);

        // Stock C: inbound delivery 8 in P1, transfer 8 from P1 to P2 -> 8 shares held
        addTransaction(p1, asOf.minusDays(30), Type.DELIVERY_INBOUND, transferred, 8);
        addTransaction(p1, asOf.minusDays(10), Type.TRANSFER_OUT, transferred, 8);
        addTransaction(p2, asOf.minusDays(10), Type.TRANSFER_IN, transferred, 8);

        // Stock D: inbound delivery 3, outbound delivery 3 -> 0 shares
        addTransaction(p1, asOf.minusDays(12), Type.DELIVERY_INBOUND, deliveredOut, 3);
        addTransaction(p1, asOf.minusDays(4), Type.DELIVERY_OUTBOUND, deliveredOut, 3);

        // Stock E: bought after asOf date -> 0 shares as of asOf
        addTransaction(p1, asOf.plusDays(3), Type.BUY, futureBuy, 5);

        Taxonomy heldOnly = createEqualWeightTaxonomy("Held Stocks", null, true);
        SyncResult heldResult = EqualWeightTaxonomySynchronizer.synchronize(client, heldOnly, asOf);

        assertThat(heldResult.matchedCount(), is(2));
        assertThat(heldOnly.getRoot().getChildren().stream().map(Classification::getName).toList(),
                        is(List.of("Stock A", "Stock C")));

        Taxonomy includeZeroShares = createEqualWeightTaxonomy("All Stocks", null, false);
        SyncResult allResult = EqualWeightTaxonomySynchronizer.synchronize(client, includeZeroShares, asOf);
        assertThat(allResult.matchedCount(), is(6));
    }

    @Test
    public void testExactOneHundredPercentWeightSumAcrossGroupSizesAndEmptyCase()
    {
        for (int count = 0; count <= 7; count++)
        {
            Client client = new Client();
            for (int ii = 1; ii <= count; ii++)
                addSecurity(client, "Security " + ii);

            Taxonomy taxonomy = createEqualWeightTaxonomy("Equal Weight " + count, null, false);
            SyncResult result = EqualWeightTaxonomySynchronizer.synchronize(client, taxonomy);

            assertThat(result.matchedCount(), is(count));
            assertThat(taxonomy.getRoot().getChildren().size(), is(count));

            if (count == 0)
            {
                assertThat(taxonomy.getRoot().getChildrenWeight(), is(0));
            }
            else
            {
                assertThat(taxonomy.getRoot().getChildrenWeight(), is(Classification.ONE_HUNDRED_PERCENT));
                int minWeight = taxonomy.getRoot().getChildren().stream().mapToInt(Classification::getWeight).min()
                                .orElseThrow();
                int maxWeight = taxonomy.getRoot().getChildren().stream().mapToInt(Classification::getWeight).max()
                                .orElseThrow();
                assertThat(maxWeight - minWeight <= 1, is(true));
            }
        }
    }

    @Test
    public void testResyncPreservesExistingClassificationMetadataAndIsIdempotent()
    {
        Client client = new Client();
        AttributeType coreAttr = addBooleanSecurityAttribute(client, "core-id", "Core", "Core");
        Portfolio portfolio = new Portfolio("Main");
        client.addPortfolio(portfolio);

        LocalDate today = LocalDate.of(2026, 12, 1);

        Security s1 = addSecurity(client, "ASML");
        Security s2 = addSecurity(client, "Ageas");
        Security s3 = addSecurity(client, "Lotus Bakeries");
        s1.getAttributes().put(coreAttr, Boolean.TRUE);
        s2.getAttributes().put(coreAttr, Boolean.TRUE);
        s3.getAttributes().put(coreAttr, Boolean.TRUE);

        addTransaction(portfolio, today.minusDays(5), Type.BUY, s1, 2);
        addTransaction(portfolio, today.minusDays(5), Type.BUY, s2, 20);
        addTransaction(portfolio, today.minusDays(5), Type.BUY, s3, 1);

        Taxonomy taxonomy = createEqualWeightTaxonomy("Single Stock Rebalancing", coreAttr.getId(), true);
        SyncResult first = EqualWeightTaxonomySynchronizer.synchronize(client, taxonomy, today);
        assertThat(first.changed(), is(true));
        assertThat(first.matchedCount(), is(3));
        assertThat(taxonomy.getRoot().getChildren().stream().mapToInt(Classification::getWeight).boxed().toList(),
                        is(List.of(3334, 3333, 3333)));

        // Customize existing classification metadata and rebalancing flag
        Classification ageasNode = taxonomy.getRoot().getChildren().get(0); // "Ageas"
        assertThat(ageasNode.getName(), is("Ageas"));
        String originalAgeasId = ageasNode.getId();
        ageasNode.setColor("#123456");
        ageasNode.setNote("Keep custom note");
        ageasNode.setKey("custom-key");
        taxonomy.setUsedForRebalancing(s2, false);

        // Re-running with no portfolio changes must be a no-op (changed == false)
        SyncResult second = EqualWeightTaxonomySynchronizer.synchronize(client, taxonomy, today);
        assertThat(second.changed(), is(false));
        assertThat(second.addedCount(), is(0));
        assertThat(second.removedCount(), is(0));

        // Exit Lotus Bakeries, rename ASML, and buy a new Core stock (Melexis)
        addTransaction(portfolio, today, Type.SELL, s3, 1);
        s1.setName("ASML Holding");
        Security s4 = addSecurity(client, "Melexis");
        s4.getAttributes().put(coreAttr, Boolean.TRUE);
        addTransaction(portfolio, today, Type.BUY, s4, 10);

        SyncResult third = EqualWeightTaxonomySynchronizer.synchronize(client, taxonomy, today);
        assertThat(third.changed(), is(true));
        assertThat(third.matchedCount(), is(3));
        assertThat(third.addedCount(), is(1));
        assertThat(third.removedCount(), is(1));

        List<Classification> updated = taxonomy.getRoot().getChildren();
        assertThat(updated.stream().map(Classification::getName).toList(),
                        is(List.of("Ageas", "ASML Holding", "Melexis")));
        assertThat(updated.get(0).getId(), is(originalAgeasId));
        assertThat(updated.get(0).getColor(), is("#123456"));
        assertThat(updated.get(0).getNote(), is("Keep custom note"));
        assertThat(updated.get(0).getKey(), is("custom-key"));
        assertThat(taxonomy.isUsedForRebalancing(s2), is(false));
        assertThat(taxonomy.getRoot().getChildrenWeight(), is(Classification.ONE_HUNDRED_PERCENT));
    }

    @Test
    public void testCopyAndClearEqualWeightMetadata()
    {
        Client client = new Client();
        Security s1 = addSecurity(client, "Stock 1");
        Security s2 = addSecurity(client, "Stock 2");

        Taxonomy taxonomy = createEqualWeightTaxonomy("Original", "attr-123", false);
        // Also verify stray root assignments are cleaned up on sync
        taxonomy.getRoot().addAssignment(new Assignment(s1, Classification.ONE_HUNDRED_PERCENT));

        AttributeType attr = addBooleanSecurityAttribute(client, "attr-123", "Core", "Core");
        s1.getAttributes().put(attr, Boolean.TRUE);
        s2.getAttributes().put(attr, Boolean.TRUE);

        EqualWeightTaxonomySynchronizer.synchronize(client, taxonomy);
        assertThat(taxonomy.getRoot().getAssignments().isEmpty(), is(true));

        Taxonomy copy = taxonomy.copy();
        assertThat(copy.isEqualWeightRebalancing(), is(true));
        assertThat(copy.getEqualWeightFilterAttributeUuid(), is("attr-123"));
        assertThat(copy.isEqualWeightOnlyHeldShares(), is(false));

        taxonomy.clearEqualWeightRebalancing();
        assertThat(taxonomy.isEqualWeightRebalancing(), is(false));
        assertThat(taxonomy.getEqualWeightFilterAttributeUuid(), is(nullValue()));
        assertThat(taxonomy.isEqualWeightOnlyHeldShares(), is(true));
        // Clearing automation keeps existing classifications untouched
        assertThat(taxonomy.getRoot().getChildren().size(), is(2));
    }

    @Test
    public void testProtobufAndXmlRoundTripPersistence() throws IOException
    {
        Client client = new Client();
        AttributeType coreAttr = addBooleanSecurityAttribute(client, "uuid-core-bool", "Core Holdings", "Core");
        Portfolio portfolio = new Portfolio("IBKR");
        client.addPortfolio(portfolio);

        for (String name : List.of("Stock A", "Stock B", "Stock C"))
        {
            Security sec = addSecurity(client, name);
            sec.setUpdatedAt(LocalDateTime.of(2026, 12, 1, 12, 0).toInstant(java.time.ZoneOffset.UTC));
            sec.getAttributes().put(coreAttr, Boolean.TRUE);
            addTransaction(portfolio, LocalDate.of(2026, 11, 1), Type.DELIVERY_INBOUND, sec, 5);
        }

        Taxonomy taxonomy = createEqualWeightTaxonomy("Single Stock Rebalancing", coreAttr.getId(), true);
        EqualWeightTaxonomySynchronizer.synchronize(client, taxonomy, LocalDate.of(2026, 12, 1));
        client.addTaxonomy(taxonomy);

        // 1. Protobuf binary round-trip
        ProtobufWriter writer = new ProtobufWriter();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writer.save(client, out);

        Client loadedProto = writer.load(new ByteArrayInputStream(out.toByteArray()));
        Taxonomy protoTaxonomy = loadedProto.getTaxonomies().get(0);
        assertThat(protoTaxonomy, is(notNullValue()));
        assertThat(protoTaxonomy.isEqualWeightRebalancing(), is(true));
        assertThat(protoTaxonomy.getEqualWeightFilterAttributeUuid(), is("uuid-core-bool"));
        assertThat(protoTaxonomy.isEqualWeightOnlyHeldShares(), is(true));
        assertThat(protoTaxonomy.getRoot().getChildren().size(), is(3));
        assertThat(protoTaxonomy.getRoot().getChildrenWeight(), is(Classification.ONE_HUNDRED_PERCENT));

        // 2. XStream XML round-trip
        File tempXml = Files.createTempFile("equal-weight-taxonomy-", ".xml").toFile();
        try
        {
            ClientFactory.save(client, tempXml);
            Client loadedXml = ClientFactory.load(tempXml, null, new NullProgressMonitor());
            Taxonomy xmlTaxonomy = loadedXml.getTaxonomies().get(0);
            assertThat(xmlTaxonomy, is(notNullValue()));
            assertThat(xmlTaxonomy.isEqualWeightRebalancing(), is(true));
            assertThat(xmlTaxonomy.getEqualWeightFilterAttributeUuid(), is("uuid-core-bool"));
            assertThat(xmlTaxonomy.isEqualWeightOnlyHeldShares(), is(true));
            assertThat(xmlTaxonomy.getRoot().getChildren().size(), is(3));
            assertThat(xmlTaxonomy.getRoot().getChildrenWeight(), is(Classification.ONE_HUNDRED_PERCENT));
        }
        finally
        {
            Files.deleteIfExists(tempXml.toPath());
        }
    }
}
