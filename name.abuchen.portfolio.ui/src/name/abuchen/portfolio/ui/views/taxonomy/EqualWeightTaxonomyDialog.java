package name.abuchen.portfolio.ui.views.taxonomy;

import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.layout.GridDataFactory;
import org.eclipse.jface.layout.GridLayoutFactory;
import org.eclipse.jface.viewers.ArrayContentProvider;
import org.eclipse.jface.viewers.ComboViewer;
import org.eclipse.jface.viewers.IStructuredSelection;
import org.eclipse.jface.viewers.LabelProvider;
import org.eclipse.jface.viewers.StructuredSelection;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.SWT;
import org.eclipse.swt.events.SelectionListener;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;

import name.abuchen.portfolio.model.AttributeType;
import name.abuchen.portfolio.model.Classification;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.EqualWeightTaxonomySynchronizer;
import name.abuchen.portfolio.model.Taxonomy;
import name.abuchen.portfolio.ui.Messages;
import name.abuchen.portfolio.ui.editor.PortfolioPart;

public class EqualWeightTaxonomyDialog extends Dialog
{
    private static final Object ALL_SECURITIES_OPTION = new Object();

    private final Client client;
    private final Taxonomy existingTaxonomy;

    private String taxonomyName;
    private boolean automationEnabled = true;
    private String filterAttributeUuid;
    private boolean onlyHeldShares = true;

    private Text nameInput;
    private ComboViewer attributeCombo;
    private Button onlyHeldCheckbox;
    private Label matchingCountLabel;

    private EqualWeightTaxonomyDialog(Shell parentShell, Client client, Taxonomy existingTaxonomy, String initialName)
    {
        super(parentShell);
        this.client = Objects.requireNonNull(client);
        this.existingTaxonomy = existingTaxonomy;

        List<AttributeType> booleanAttributes = EqualWeightTaxonomySynchronizer.getBooleanSecurityAttributes(client);

        if (existingTaxonomy != null)
        {
            this.taxonomyName = existingTaxonomy.getName();
            this.automationEnabled = true;
            this.filterAttributeUuid = existingTaxonomy.getEqualWeightFilterAttributeUuid();
            this.onlyHeldShares = existingTaxonomy.isEqualWeightOnlyHeldShares();
        }
        else
        {
            this.taxonomyName = initialName != null && !initialName.isBlank() ? initialName
                            : Messages.LabelSingleStockRebalancingDefaultName;
            this.automationEnabled = true;
            this.filterAttributeUuid = booleanAttributes.size() == 1 ? booleanAttributes.get(0).getId() : null;
            this.onlyHeldShares = true;
        }
    }

    public static EqualWeightTaxonomyDialog forCreation(Shell parentShell, Client client, String initialName)
    {
        return new EqualWeightTaxonomyDialog(parentShell, client, null, initialName);
    }

    public static EqualWeightTaxonomyDialog forConfiguration(Shell parentShell, Client client, Taxonomy taxonomy)
    {
        return new EqualWeightTaxonomyDialog(parentShell, client, Objects.requireNonNull(taxonomy), null);
    }

    public static boolean createAndOpenTaxonomy(Shell parentShell, PortfolioPart part, Client client,
                    String initialName)
    {
        EqualWeightTaxonomyDialog dialog = forCreation(parentShell, client, initialName);
        if (dialog.open() != Window.OK)
            return false;

        String name = dialog.getTaxonomyName().trim();
        if (name.isEmpty())
            return false;

        Taxonomy taxonomy = new Taxonomy(name);
        taxonomy.setRootNode(new Classification(UUID.randomUUID().toString(), name));
        taxonomy.configureEqualWeightRebalancing(dialog.getFilterAttributeUuid(), dialog.isOnlyHeldShares());
        EqualWeightTaxonomySynchronizer.synchronize(client, taxonomy);

        client.addTaxonomy(taxonomy);
        client.markDirty();

        // the rebalancing page (index 1) is the purpose of this taxonomy
        part.getPreferenceStore().setValue(TaxonomyView.class.getSimpleName() + "-VIEW-" + taxonomy.getId(), 1); //$NON-NLS-1$
        part.activateView(TaxonomyView.class, taxonomy);
        return true;
    }

    public static boolean configureAndSyncTaxonomy(Shell parentShell, PortfolioPart part, Client client,
                    Taxonomy taxonomy)
    {
        EqualWeightTaxonomyDialog dialog = forConfiguration(parentShell, client, taxonomy);
        if (dialog.open() != Window.OK)
            return false;

        if (!dialog.isAutomationEnabled())
        {
            if (taxonomy.isEqualWeightRebalancing())
            {
                taxonomy.clearEqualWeightRebalancing();
                client.markDirty();
                return true;
            }
            return false;
        }

        boolean configChanged = !taxonomy.isEqualWeightRebalancing()
                        || !Objects.equals(taxonomy.getEqualWeightFilterAttributeUuid(),
                                        dialog.getFilterAttributeUuid())
                        || taxonomy.isEqualWeightOnlyHeldShares() != dialog.isOnlyHeldShares();

        taxonomy.configureEqualWeightRebalancing(dialog.getFilterAttributeUuid(), dialog.isOnlyHeldShares());
        var syncResult = EqualWeightTaxonomySynchronizer.synchronize(client, taxonomy);

        if (configChanged || syncResult.changed())
        {
            client.markDirty();
            if (syncResult.changed())
                part.activateView(TaxonomyView.class, taxonomy);
            return true;
        }

        return false;
    }

    public String getTaxonomyName()
    {
        return taxonomyName;
    }

    public boolean isAutomationEnabled()
    {
        return automationEnabled;
    }

    public String getFilterAttributeUuid()
    {
        return filterAttributeUuid;
    }

    public boolean isOnlyHeldShares()
    {
        return onlyHeldShares;
    }

    @Override
    protected void configureShell(Shell shell)
    {
        super.configureShell(shell);
        shell.setText(Messages.LabelEqualWeightTaxonomy);
    }

    @Override
    protected Control createContents(Composite parent)
    {
        Control contents = super.createContents(parent);
        validateInput();
        return contents;
    }

    @Override
    protected Control createDialogArea(Composite parent)
    {
        Composite composite = (Composite) super.createDialogArea(parent);

        Composite editArea = new Composite(composite, SWT.NONE);
        GridLayoutFactory.fillDefaults().numColumns(2).spacing(10, 8).applyTo(editArea);
        GridDataFactory.fillDefaults().grab(true, true).hint(420, SWT.DEFAULT).applyTo(editArea);

        if (existingTaxonomy == null)
        {
            Label nameLabel = new Label(editArea, SWT.NONE);
            nameLabel.setText(Messages.DialogTaxonomyNamePrompt);

            nameInput = new Text(editArea, SWT.BORDER);
            nameInput.setText(taxonomyName);
            GridDataFactory.fillDefaults().grab(true, false).applyTo(nameInput);
            nameInput.addModifyListener(e -> {
                taxonomyName = nameInput.getText();
                validateInput();
            });
        }
        else if (existingTaxonomy.isEqualWeightRebalancing())
        {
            Button enableCheckbox = new Button(editArea, SWT.CHECK);
            enableCheckbox.setText(Messages.LabelEqualWeightEnableAutomation);
            enableCheckbox.setSelection(automationEnabled);
            GridDataFactory.fillDefaults().span(2, 1).grab(true, false).applyTo(enableCheckbox);
            enableCheckbox.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> {
                automationEnabled = enableCheckbox.getSelection();
                updateControlEnablement();
                updateMatchingCountLabel();
            }));
        }

        Label attrLabel = new Label(editArea, SWT.NONE);
        attrLabel.setText(Messages.LabelEqualWeightFilterAttribute);

        attributeCombo = new ComboViewer(editArea, SWT.READ_ONLY);
        attributeCombo.setContentProvider(ArrayContentProvider.getInstance());
        attributeCombo.setLabelProvider(new LabelProvider()
        {
            @Override
            public String getText(Object element)
            {
                if (element == ALL_SECURITIES_OPTION)
                    return Messages.LabelEqualWeightAllSecurities;
                if (element instanceof AttributeType attr)
                    return formatAttributeLabel(attr);
                return super.getText(element);
            }
        });
        GridDataFactory.fillDefaults().grab(true, false).applyTo(attributeCombo.getControl());

        List<AttributeType> booleanAttributes = EqualWeightTaxonomySynchronizer.getBooleanSecurityAttributes(client);
        List<Object> options = new ArrayList<>(booleanAttributes.size() + 1);
        options.add(ALL_SECURITIES_OPTION);
        options.addAll(booleanAttributes);
        attributeCombo.setInput(options);

        Object initialSelection = ALL_SECURITIES_OPTION;
        if (filterAttributeUuid != null)
        {
            for (AttributeType attr : booleanAttributes)
            {
                if (filterAttributeUuid.equals(attr.getId()))
                {
                    initialSelection = attr;
                    break;
                }
            }
            if (initialSelection == ALL_SECURITIES_OPTION)
                filterAttributeUuid = null;
        }
        attributeCombo.setSelection(new StructuredSelection(initialSelection));

        attributeCombo.addSelectionChangedListener(event -> {
            Object selected = ((IStructuredSelection) event.getSelection()).getFirstElement();
            filterAttributeUuid = selected instanceof AttributeType attr ? attr.getId() : null;
            updateMatchingCountLabel();
        });

        onlyHeldCheckbox = new Button(editArea, SWT.CHECK);
        onlyHeldCheckbox.setText(Messages.LabelEqualWeightOnlyHeldShares);
        onlyHeldCheckbox.setSelection(onlyHeldShares);
        GridDataFactory.fillDefaults().span(2, 1).grab(true, false).applyTo(onlyHeldCheckbox);
        onlyHeldCheckbox.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> {
            onlyHeldShares = onlyHeldCheckbox.getSelection();
            updateMatchingCountLabel();
        }));

        matchingCountLabel = new Label(editArea, SWT.NONE);
        GridDataFactory.fillDefaults().span(2, 1).grab(true, false).applyTo(matchingCountLabel);

        updateControlEnablement();
        updateMatchingCountLabel();

        return composite;
    }

    @Override
    protected void okPressed()
    {
        if (existingTaxonomy != null && automationEnabled && !existingTaxonomy.isEqualWeightRebalancing()
                        && (!existingTaxonomy.getRoot().getChildren().isEmpty()
                                        || !existingTaxonomy.getRoot().getAssignments().isEmpty()))
        {
            boolean confirmed = MessageDialog.openConfirm(getShell(), Messages.LabelEqualWeightTaxonomy, MessageFormat
                            .format(Messages.MsgConfirmReplaceEqualWeightClassifications, existingTaxonomy.getName()));
            if (!confirmed)
                return;
        }

        super.okPressed();
    }

    private void validateInput()
    {
        Control okButton = getButton(IDialogConstants.OK_ID);
        if (okButton != null)
            okButton.setEnabled(existingTaxonomy != null || (taxonomyName != null && !taxonomyName.trim().isEmpty()));
    }

    private void updateControlEnablement()
    {
        if (attributeCombo != null && !attributeCombo.getControl().isDisposed())
            attributeCombo.getControl().setEnabled(automationEnabled);
        if (onlyHeldCheckbox != null && !onlyHeldCheckbox.isDisposed())
            onlyHeldCheckbox.setEnabled(automationEnabled);
    }

    private void updateMatchingCountLabel()
    {
        if (matchingCountLabel == null || matchingCountLabel.isDisposed())
            return;

        if (!automationEnabled)
        {
            matchingCountLabel.setText(""); //$NON-NLS-1$
            return;
        }

        int count = EqualWeightTaxonomySynchronizer
                        .findMatchingSecurities(client, filterAttributeUuid, onlyHeldShares).size();
        matchingCountLabel.setText(MessageFormat.format(Messages.LabelEqualWeightMatchingSecurities, count));
    }

    private static String formatAttributeLabel(AttributeType attribute)
    {
        String name = attribute.getName();
        String col = attribute.getColumnLabel();
        if (name != null && !name.isBlank() && col != null && !col.isBlank() && !name.equals(col))
            return name + " (" + col + ")"; //$NON-NLS-1$ //$NON-NLS-2$
        if (name != null && !name.isBlank())
            return name;
        return col != null && !col.isBlank() ? col : attribute.getId();
    }
}
