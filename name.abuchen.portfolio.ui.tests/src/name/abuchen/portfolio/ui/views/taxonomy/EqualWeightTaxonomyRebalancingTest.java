package name.abuchen.portfolio.ui.views.taxonomy;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.CoreMatchers.nullValue;
import static org.hamcrest.MatcherAssert.assertThat;

import java.time.LocalDate;
import java.util.UUID;

import org.junit.Test;

import name.abuchen.portfolio.model.Account;
import name.abuchen.portfolio.model.AccountTransaction;
import name.abuchen.portfolio.model.AttributeFieldType;
import name.abuchen.portfolio.model.AttributeType;
import name.abuchen.portfolio.model.Classification;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.EqualWeightTaxonomySynchronizer;
import name.abuchen.portfolio.model.LatestSecurityPrice;
import name.abuchen.portfolio.model.Portfolio;
import name.abuchen.portfolio.model.PortfolioTransaction;
import name.abuchen.portfolio.model.PortfolioTransaction.Type;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.Taxonomy;
import name.abuchen.portfolio.money.CurrencyUnit;
import name.abuchen.portfolio.money.ExchangeRateProviderFactory;
import name.abuchen.portfolio.money.Money;
import name.abuchen.portfolio.money.Values;

@SuppressWarnings("nls")
public class EqualWeightTaxonomyRebalancingTest
{
    @Test
    public void testTaxonomyModelRebalancesOnlyMatchedStocksWithZeroWeightErrors()
    {
        Client client = new Client();

        AttributeType coreAttr = new AttributeType("core-attr");
        coreAttr.setName("Core");
        coreAttr.setColumnLabel("Core");
        coreAttr.setTarget(Security.class);
        coreAttr.setType(Boolean.class);
        coreAttr.setConverter(AttributeFieldType.BOOLEAN.getConverterClass());
        client.getSettings().addAttributeType(coreAttr);

        Account cash = new Account("Cash Account");
        cash.setCurrencyCode(CurrencyUnit.EUR);
        cash.addTransaction(new AccountTransaction(LocalDate.now().atStartOfDay(), CurrencyUnit.EUR,
                        Values.Amount.factorize(5000), null, AccountTransaction.Type.DEPOSIT));
        client.addAccount(cash);

        Portfolio portfolio = new Portfolio("Stocks");
        portfolio.setReferenceAccount(cash);
        client.addPortfolio(portfolio);

        // 3 Core stocks (actual values: 1000 EUR, 2000 EUR, 3000 EUR -> 6000 EUR total Core bucket, target ~2000 EUR each)
        Security s1 = createPricedSecurity(client, portfolio, "Core A", 100, 10, coreAttr, true); // 1,000 EUR
        Security s2 = createPricedSecurity(client, portfolio, "Core B", 100, 20, coreAttr, true); // 2,000 EUR
        Security s3 = createPricedSecurity(client, portfolio, "Core C", 100, 30, coreAttr, true); // 3,000 EUR

        // 1 Non-Core ETF (actual value: 10,000 EUR -> goes into Without Classification and is excluded from target)
        Security etf = createPricedSecurity(client, portfolio, "World ETF", 100, 100, coreAttr, false);

        Taxonomy taxonomy = new Taxonomy("Single Stock Rebalancing");
        taxonomy.setRootNode(new Classification(UUID.randomUUID().toString(), taxonomy.getName()));
        taxonomy.configureEqualWeightRebalancing(coreAttr.getId(), true);

        EqualWeightTaxonomySynchronizer.synchronize(client, taxonomy);

        TaxonomyModel model = new TaxonomyModel(new ExchangeRateProviderFactory(client), client, taxonomy);

        // Verify zero weight errors across the entire tree (even for N=3 -> 33.34%, 33.33%, 33.33%)
        model.visitAll(node -> assertThat(node.getName(), model.hasWeightError(node), is(false)));

        // Classification root target must equal the 6,000 EUR Core bucket (ignoring 10,000 EUR ETF + 5,000 EUR cash)
        assertThat(model.getClassificationRootNode().getActual(), is(Money.of(CurrencyUnit.EUR, Values.Amount.factorize(6000))));
        assertThat(model.getClassificationRootNode().getTarget(), is(Money.of(CurrencyUnit.EUR, Values.Amount.factorize(6000))));

        var solution = model.getRebalancingSolution();
        assertThat(solution.isExact(s1), is(true));
        assertThat(solution.isAmbigous(s1), is(false));
        assertThat(solution.getMoney(etf), is(nullValue()));

        // Core A (~33.34% of 6000 = 2000.40 EUR): +1000.40 EUR
        // Core B (33.33% of 6000 = 1999.80 EUR): -0.20 EUR
        // Core C (33.33% of 6000 = 1999.80 EUR): -1000.20 EUR
        assertThat(solution.getMoney(s1), is(Money.of(CurrencyUnit.EUR, Values.Amount.factorize(1000.40))));
        assertThat(solution.getMoney(s2), is(Money.of(CurrencyUnit.EUR, Values.Amount.factorize(-0.20))));
        assertThat(solution.getMoney(s3), is(Money.of(CurrencyUnit.EUR, Values.Amount.factorize(-1000.20))));

        // Adding 3,000 EUR amountToInvest splits the new cash across the 3 Core stocks only
        model.setAmountToInvest(Money.of(CurrencyUnit.EUR, Values.Amount.factorize(3000)));
        var inflowSolution = model.getRebalancingSolution();
        long sumRebalance = inflowSolution.getMoney(s1).getAmount() + inflowSolution.getMoney(s2).getAmount()
                        + inflowSolution.getMoney(s3).getAmount();
        assertThat(sumRebalance, is(Values.Amount.factorize(3000)));
        assertThat(inflowSolution.getMoney(etf), is(nullValue()));
    }

    private static Security createPricedSecurity(Client client, Portfolio portfolio, String name, double quoteEur,
                    double shares, AttributeType attr, boolean checked)
    {
        Security security = new Security(name, CurrencyUnit.EUR);
        security.setLatest(new LatestSecurityPrice(LocalDate.now(), Values.Quote.factorize(quoteEur)));
        security.getAttributes().put(attr, Boolean.valueOf(checked));
        client.addSecurity(security);

        portfolio.addTransaction(new PortfolioTransaction(LocalDate.now().minusDays(1).atStartOfDay(), CurrencyUnit.EUR,
                        Values.Amount.factorize(quoteEur * shares), security, Values.Share.factorize(shares), Type.BUY,
                        0, 0));
        return security;
    }
}
