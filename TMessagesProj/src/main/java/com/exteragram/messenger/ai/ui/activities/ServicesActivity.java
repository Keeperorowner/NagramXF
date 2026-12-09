package com.exteragram.messenger.ai.ui.activities;

import android.app.Activity;
import android.content.Context;
import android.view.View;
import android.widget.TextView;

import com.exteragram.messenger.ai.AiConfig;
import com.exteragram.messenger.ai.AiController;
import com.exteragram.messenger.ai.data.Service;
import com.exteragram.messenger.preferences.BasePreferencesActivity;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;

import java.util.ArrayList;
import java.util.List;

/**
 * Manages saved AI services with radio selection, long-press actions, and a new-service button.
 */
public class ServicesActivity extends BasePreferencesActivity implements NotificationCenter.NotificationCenterDelegate {

    private static final int ID_NEW_SERVICE = 1;
    private static final int ID_SERVICE_BASE = 100;

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    protected CharSequence getTitle() {
        return LocaleController.getString(R.string.AIChatServices);
    }

    @Override
    public boolean onFragmentCreate() {
        getNotificationCenter().addObserver(this, NotificationCenter.servicesUpdated);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        getNotificationCenter().removeObserver(this, NotificationCenter.servicesUpdated);
        super.onFragmentDestroy();
    }

    @Override
    public View createView(Context context) {
        View view = super.createView(context);
        setHeaderTitle(null);
        listView.addOnScrollListener(new androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(androidx.recyclerview.widget.RecyclerView recyclerView, int dx, int dy) {
                updateHeaderTitle();
            }
        });
        updateHeaderTitle();
        return view;
    }

    @Override
    public void onResume() {
        super.onResume();
        reloadServices();
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.servicesUpdated) {
            reloadServices();
        }
    }

    private void reloadServices() {
        AiController.getInstance().loadServices();
        if (getContext() == null || fragmentView == null || listView == null || listView.adapter == null) {
            return;
        }
        listView.adapter.update(true);
    }

    private void setHeaderTitle(CharSequence title) {
        if (simpleActionBar != null) {
            simpleActionBar.setTitle(title);
        } else {
            actionBar.setTitle(title);
        }
    }

    private void updateHeaderTitle() {
        if (listView == null || listView.layoutManager == null) {
            return;
        }
        boolean topVisible = listView.layoutManager.findFirstVisibleItemPosition() <= 0;
        setHeaderTitle(topVisible ? null : getTitle());
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        items.add(UItem.asTopView(
                getTitle(),
                LocaleController.getString(R.string.AIChatServicesInfo),
                "exteraGramPlaceholders",
                "🔑"
        ));
        items.add(UItem.asHeader(LocaleController.getString(R.string.AIChatServices)));
        List<Service> services = AiController.getInstance().getAll();
        for (int i = 0; i < services.size(); i++) {
            Service service = services.get(i);
            String model = service.getModel() != null ? service.getModel() : "";
            String url = service.getUrl() != null ? service.getUrl() : "";
            UItem item = UItem.asRadio2(ID_SERVICE_BASE + i, model, url).setChecked(service.isSelected());
            item.object = service;
            items.add(item);
        }
        items.add(UItem.asButton(ID_NEW_SERVICE, R.drawable.msg_add, LocaleController.getString(R.string.AIChatNewService)).accent());
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item.id == ID_NEW_SERVICE) {
            presentFragment(new EditServiceActivity());
            return;
        }
        if (item.id >= ID_SERVICE_BASE && item.object instanceof Service) {
            Service service = (Service) item.object;
            if (service.isSelected()) {
                return;
            }
            AiConfig.setSelectedServices(service);
            if (listView != null && listView.adapter != null) {
                listView.adapter.update(true);
            }
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        if (!(item.object instanceof Service)) {
            return false;
        }
        Service service = (Service) item.object;
        ItemOptions options = ItemOptions.makeOptions(this, view);
        options.add(R.drawable.msg_edit, LocaleController.getString(R.string.Edit), () ->
                presentFragment(new EditServiceActivity(service)));
        options.add(R.drawable.msg_copy, LocaleController.getString(R.string.Copy), () -> {
            String url = service.getUrl() != null ? service.getUrl() : "";
            String model = service.getModel() != null ? service.getModel() : "";
            String key = service.getKey() != null ? service.getKey() : "";
            if (AndroidUtilities.addToClipboard(url + '\n' + model + '\n' + key)) {
                BulletinFactory.of(this).createCopyBulletin(LocaleController.getString(R.string.TextCopied)).show();
            }
        });
        options.add(R.drawable.msg_delete, LocaleController.getString(R.string.Delete), true, () ->
                confirmDeleteService(service));
        options.setGravity(LocaleController.isRTL ? 3 : 5);
        options.setScrimViewBackground(listView.getClipBackground(view));
        options.show();
        return true;
    }

    private void confirmDeleteService(Service service) {
        Activity activity = getParentActivity();
        if (activity == null) {
            return;
        }
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(LocaleController.getString(R.string.Delete))
                .setMessage(AndroidUtilities.replaceTags(
                        LocaleController.formatString(R.string.AIChatDeleteServiceInfo, service.getShortModel())))
                .setPositiveButton(LocaleController.getString(R.string.Delete), (d, w) -> deleteService(service))
                .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                .create();
        showDialog(dialog);
        View button = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (button instanceof TextView) {
            ((TextView) button).setTextColor(Theme.getColor(Theme.key_text_RedBold));
        }
    }

    private void deleteService(Service service) {
        boolean wasSelected = service.isSelected();
        if (AiController.getInstance().removeService(service)) {
            if (wasSelected) {
                AiConfig.clearSelectedService();
                if (!AiController.getInstance().isServicesEmpty()) {
                    AiConfig.setSelectedServices(AiController.getInstance().getAll().get(0));
                }
            }
            getNotificationCenter().postNotificationName(NotificationCenter.servicesUpdated);
            if (fragmentView != null && listView != null && listView.adapter != null) {
                listView.adapter.update(true);
            }
        }
    }
}
