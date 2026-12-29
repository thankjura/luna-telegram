package ru.slie.luna.plugins.telegram.web;

import org.springframework.stereotype.Component;
import ru.slie.luna.locale.I18nResolver;
import ru.slie.luna.plugins.telegram.service.TelegramIcons;
import ru.slie.luna.web.WebItem;
import ru.slie.luna.web.WebSection;

import java.util.Map;

@Component
public class TelegramProfileWebItem implements WebItem {
    private final I18nResolver i18n;

    public TelegramProfileWebItem(I18nResolver i18n) {
        this.i18n = i18n;
    }

    @Override
    public String getId() {
        return "telegram-profile";
    }

    @Override
    public String getLocation() {
        return WebSection.USER_PROFILE_SECTION;
    }

    @Override
    public int getOrder() {
        return 100;
    }

    @Override
    public String getName() {
        return i18n.getText("tg.web.item.profile.label");
    }

    @Override
    public String getIconUrl() {
        return TelegramIcons.TELEGRAM_MASK_ICON;
    }

    @Override
    public String getRouteName() {
        return "profileTelegramSettings";
    }

    @Override
    public Map<String, String> getRouteParams() {
        return Map.of();
    }
}
