package ru.slie.luna.plugins.telegram.web;

import org.springframework.stereotype.Component;
import ru.slie.luna.locale.I18nResolver;
import ru.slie.luna.plugins.telegram.service.TelegramIcons;
import ru.slie.luna.web.WebItem;
import ru.slie.luna.web.WebSection;

import java.util.Map;

@Component
public class TelegramAdminWebItem implements WebItem {
    private final I18nResolver i18n;

    public TelegramAdminWebItem(I18nResolver i18n) {
        this.i18n = i18n;
    }

    @Override
    public String getId() {
        return "telegram-admin";
    }

    @Override
    public String getLocation() {
        return WebSection.ADMIN_PLUGINS_SECTION;
    }

    @Override
    public int getOrder() {
        return 400;
    }

    @Override
    public String getName() {
        return i18n.getText("tg.web.item.admin.label");
    }

    @Override
    public String getIconUrl() {
        return TelegramIcons.TELEGRAM_MASK_ICON;
    }

    @Override
    public String getRouteName() {
        return "adminTelegramSettings";
    }

    @Override
    public Map<String, String> getRouteParams() {
        return Map.of();
    }
}
