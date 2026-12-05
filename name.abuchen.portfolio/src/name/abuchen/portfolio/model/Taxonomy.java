package name.abuchen.portfolio.model;

import java.beans.PropertyChangeListener;
import java.beans.PropertyChangeSupport;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import name.abuchen.portfolio.model.Classification.Assignment;

public class Taxonomy
{
    public static interface Visitor
    {
        default void visit(Classification classification)
        {
            // to be sub-classed
        }

        default void visit(Classification classification, Assignment assignment)
        {
            // to be sub-classed
        }
    }

    private transient PropertyChangeSupport propertyChangeSupport = new PropertyChangeSupport(this); // NOSONAR

    private String id;
    private String name;
    private String source;

    private List<String> dimensions;
    private Classification root;

    public Taxonomy()
    {
        // needed for xstream de-serialization
    }

    public Taxonomy(String name)
    {
        this(UUID.randomUUID().toString(), name);
    }

    /* package */ Taxonomy(String id, String name)
    {
        this.id = id;
        this.name = name;
    }

    public String getId()
    {
        return id;
    }

    /* package */void setId(String id)
    {
        this.id = id;
    }

    public String getName()
    {
        return name;
    }

    public void setName(String name)
    {
        propertyChangeSupport.firePropertyChange("name", this.name, this.name = name); // NOSONAR //$NON-NLS-1$
    }

    /**
     * Renames the taxonomy and its root node. The root node is shown as top
     * row of the taxonomy tree and gets the taxonomy name when a taxonomy is
     * created.
     */
    public void rename(String name)
    {
        setName(name);

        if (root != null)
            root.setName(name);
    }

    public void setSource(String source)
    {
        this.source = source;
    }

    public String getSource()
    {
        return source;
    }

    public List<String> getDimensions()
    {
        return dimensions;
    }

    public void setDimensions(List<String> dimensions)
    {
        this.dimensions = dimensions;
    }

    public Classification getRoot()
    {
        return root;
    }

    public void setRootNode(Classification node)
    {
        this.root = node;
    }

    public Classification getClassificationById(String id)
    {
        if (id == null)
            return null;

        LinkedList<Classification> stack = new LinkedList<>();
        stack.addAll(getRoot().getChildren());

        while (!stack.isEmpty())
        {
            Classification c = stack.removeFirst();
            if (id.equals(c.getId()))
                return c;
            stack.addAll(c.getChildren());
        }

        return null;
    }

    public List<Classification> getClassifications(final InvestmentVehicle vehicle)
    {
        final List<Classification> answer = new ArrayList<>();

        foreach(new Visitor()
        {
            @Override
            public void visit(Classification classification, Assignment assignment)
            {
                if (vehicle.equals(assignment.getInvestmentVehicle()))
                    answer.add(classification);
            }
        });

        return answer;
    }

    /**
     * Returns the classifications of all assigned investment vehicles,
     * collected in a single pass over the taxonomy. The order of the
     * classifications per investment vehicle is identical to
     * {@link #getClassifications(InvestmentVehicle)}.
     */
    public Map<InvestmentVehicle, List<Classification>> getClassificationsByInvestmentVehicle()
    {
        final Map<InvestmentVehicle, List<Classification>> answer = new HashMap<>();

        foreach(new Visitor()
        {
            @Override
            public void visit(Classification classification, Assignment assignment)
            {
                answer.computeIfAbsent(assignment.getInvestmentVehicle(), v -> new ArrayList<>()).add(classification);
            }
        });

        return answer;
    }

    public List<Classification> getAllClassifications()
    {
        List<Classification> answer = new ArrayList<>();

        foreach(new Visitor()
        {
            @Override
            public void visit(Classification classification)
            {
                answer.add(classification);
            }
        });

        return answer;
    }

    public int getHeigth()
    {
        return getHeight(root);
    }

    private int getHeight(Classification classification)
    {
        int answer = 0;

        for (Classification c : classification.getChildren())
            answer = Math.max(getHeight(c), answer);

        return 1 + answer;
    }

    public void foreach(Visitor visitor)
    {
        root.accept(visitor);
    }

    /**
     * Returns a full copy of the taxonomy including all assignments but with
     * newly generated UUIDs.
     */
    public Taxonomy copy()
    {
        Taxonomy copy = new Taxonomy(this.name);
        if (this.dimensions != null)
            copy.setDimensions(new ArrayList<>(this.dimensions));
        copy.setRootNode(this.root.copy());
        return copy;
    }

    private Object readResolve()
    {
        propertyChangeSupport = new PropertyChangeSupport(this);
        return this;
    }

    public void addPropertyChangeListener(PropertyChangeListener listener)
    {
        propertyChangeSupport.addPropertyChangeListener(listener);
    }

    public void addPropertyChangeListener(String propertyName, PropertyChangeListener listener)
    {
        propertyChangeSupport.addPropertyChangeListener(propertyName, listener);
    }

    public void removePropertyChangeListener(PropertyChangeListener listener)
    {
        propertyChangeSupport.removePropertyChangeListener(listener);
    }

    @Override
    public String toString()
    {
        return name;
    }

    private static final String USED_FOR_REBALANCING_PREFIX = "rebalancing-included:"; //$NON-NLS-1$
    private static final boolean USED_FOR_REBALANCING_DEFAULT_VALUE = true;

    private static final String EQUAL_WEIGHT_SYNC_MODE_KEY = "rebalancing.autoSyncMode"; //$NON-NLS-1$
    private static final String EQUAL_WEIGHT_SYNC_MODE_VALUE = "EQUAL_WEIGHT_SECURITIES"; //$NON-NLS-1$
    private static final String EQUAL_WEIGHT_FILTER_ATTR_KEY = "rebalancing.filterAttributeUuid"; //$NON-NLS-1$
    private static final String EQUAL_WEIGHT_ONLY_HELD_KEY = "rebalancing.onlyHeldShares"; //$NON-NLS-1$

    private static String getUsedForRebalancingKey(InvestmentVehicle investmentVehicle)
    {
        return USED_FOR_REBALANCING_PREFIX + investmentVehicle.getUUID();
    }

    public boolean isUsedForRebalancing(InvestmentVehicle investmentVehicle)
    {
        Object value = root.getData(getUsedForRebalancingKey(investmentVehicle));
        if (!(value instanceof Boolean))
            return USED_FOR_REBALANCING_DEFAULT_VALUE;
        else
            return (boolean) value;
    }

    public void setUsedForRebalancing(InvestmentVehicle investmentVehicle, boolean usedForRebalancing)
    {
        root.setData(getUsedForRebalancingKey(investmentVehicle), usedForRebalancing);
    }

    public boolean isEqualWeightRebalancing()
    {
        return root != null && EQUAL_WEIGHT_SYNC_MODE_VALUE.equals(root.getData(EQUAL_WEIGHT_SYNC_MODE_KEY));
    }

    public String getEqualWeightFilterAttributeUuid()
    {
        if (root == null)
            return null;

        Object value = root.getData(EQUAL_WEIGHT_FILTER_ATTR_KEY);
        if (value instanceof String uuid && !uuid.isBlank())
            return uuid;

        return null;
    }

    public boolean isEqualWeightOnlyHeldShares()
    {
        if (root == null)
            return true;

        Object value = root.getData(EQUAL_WEIGHT_ONLY_HELD_KEY);
        if (value instanceof Boolean b)
            return b;

        return true;
    }

    public void configureEqualWeightRebalancing(String filterAttributeUuid, boolean onlyHeldShares)
    {
        if (root == null)
            throw new IllegalStateException("Taxonomy root node must not be null"); //$NON-NLS-1$

        root.setData(EQUAL_WEIGHT_SYNC_MODE_KEY, EQUAL_WEIGHT_SYNC_MODE_VALUE);
        root.setData(EQUAL_WEIGHT_FILTER_ATTR_KEY,
                        filterAttributeUuid != null && !filterAttributeUuid.isBlank() ? filterAttributeUuid : null);
        root.setData(EQUAL_WEIGHT_ONLY_HELD_KEY, Boolean.valueOf(onlyHeldShares));
    }

    public void clearEqualWeightRebalancing()
    {
        if (root == null)
            return;

        root.setData(EQUAL_WEIGHT_SYNC_MODE_KEY, null);
        root.setData(EQUAL_WEIGHT_FILTER_ATTR_KEY, null);
        root.setData(EQUAL_WEIGHT_ONLY_HELD_KEY, null);
    }
}
