package ru.slie.luna.plugins.telegram.rest;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import ru.slie.luna.exception.ValidateException;
import ru.slie.luna.permission.GlobalPermissionManager;
import ru.slie.luna.plugins.telegram.bot.TelegramApiException;
import ru.slie.luna.plugins.telegram.bot.TelegramModels.BotInfo;
import ru.slie.luna.plugins.telegram.db.TelegramUserLinkEntity;
import ru.slie.luna.plugins.telegram.service.TelegramConfigService;
import ru.slie.luna.plugins.telegram.service.TelegramConfigService.ConfigSnapshot;
import ru.slie.luna.plugins.telegram.service.TelegramConfigService.UpdateConfigRequest;
import ru.slie.luna.plugins.telegram.service.TelegramUserLinkService;
import ru.slie.luna.security.AuthenticationContext;
import ru.slie.luna.user.User;
import ru.slie.luna.user.UserManager;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/admin")
public class TelegramAdminRest {
    private final AuthenticationContext auth;
    private final GlobalPermissionManager globalPermissions;
    private final TelegramConfigService configService;
    private final TelegramUserLinkService linkService;
    private final UserManager userManager;

    public TelegramAdminRest(AuthenticationContext auth,
                             GlobalPermissionManager globalPermissions,
                             TelegramConfigService configService,
                             TelegramUserLinkService linkService,
                             UserManager userManager) {
        this.auth = auth;
        this.globalPermissions = globalPermissions;
        this.configService = configService;
        this.linkService = linkService;
        this.userManager = userManager;
    }

    public record SettingsDto(
            boolean enabled,
            boolean hasBotToken,
            @Nullable String botUsername,
            @Nullable String botDisplayName,
            @Nullable String apiBaseUrl,
            String proxyType,
            @Nullable String proxyHost,
            @Nullable Integer proxyPort,
            @Nullable String proxyUsername,
            boolean hasProxyPassword,
            String recipientScope,
            int coalesceSeconds,
            int maxFilterIssues,
            boolean enableReplyComments,
            boolean enableStatusActions
    ) {
        static SettingsDto from(ConfigSnapshot c) {
            return new SettingsDto(
                    c.enabled(),
                    c.hasBotToken(),
                    c.botUsername(),
                    c.botDisplayName(),
                    c.apiBaseUrl(),
                    c.proxyType(),
                    c.proxyHost(),
                    c.proxyPort(),
                    c.proxyUsername(),
                    c.hasProxyPassword(),
                    c.recipientScope().name(),
                    c.coalesceSeconds(),
                    c.maxFilterIssues(),
                    c.enableReplyComments(),
                    c.enableStatusActions()
            );
        }
    }

    public record TestConnectionRequest(
            @Nullable String botToken,
            @Nullable String apiBaseUrl,
            @Nullable String proxyType,
            @Nullable String proxyHost,
            @Nullable Integer proxyPort,
            @Nullable String proxyUsername,
            @Nullable String proxyPassword
    ) {}

    public record TestConnectionResponse(boolean ok, @Nullable String username, @Nullable String firstName, @Nullable String error) {}

    public record LinkedUserDto(
            Long userId,
            @Nullable String login,
            @Nullable String displayName,
            @Nullable String telegramUsername,
            @Nullable String telegramDisplayName,
            boolean blocked,
            @Nullable Instant mutedUntil,
            Instant linkedAt
    ) {}

    private User requireAdmin() {
        User user = auth.getCurrentUser();
        if (user == null || !globalPermissions.hasAdminPerms(user)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return user;
    }

    @GetMapping("/settings")
    public SettingsDto getSettings() {
        requireAdmin();
        return SettingsDto.from(configService.getConfig());
    }

    @PutMapping("/settings")
    public SettingsDto updateSettings(@RequestBody UpdateConfigRequest request) throws ValidateException {
        User admin = requireAdmin();
        ConfigSnapshot updated = configService.updateConfig(request, admin);
        return SettingsDto.from(updated);
    }

    @PostMapping("/test-connection")
    public TestConnectionResponse testConnection(@RequestBody(required = false) TestConnectionRequest request) {
        requireAdmin();
        TestConnectionRequest req = request != null
                ? request
                : new TestConnectionRequest(null, null, null, null, null, null, null);
        try {
            BotInfo info = configService.testConnection(
                    req.botToken(),
                    req.apiBaseUrl(),
                    req.proxyType(),
                    req.proxyHost(),
                    req.proxyPort(),
                    req.proxyUsername(),
                    req.proxyPassword()
            );
            return new TestConnectionResponse(true, info.username(), info.firstName(), null);
        } catch (TelegramApiException e) {
            return new TestConnectionResponse(false, null, null, e.getMessage());
        }
    }

    @GetMapping("/links")
    public List<LinkedUserDto> listLinks() {
        requireAdmin();
        List<TelegramUserLinkEntity> links = linkService.listAll();
        if (links.isEmpty()) {
            return List.of();
        }
        List<Long> userIds = links.stream().map(l -> l.userId).toList();
        Map<Long, User> users = new HashMap<>();
        List<User> loaded = userManager.getByIds(userIds);
        if (loaded != null) {
            for (User u : loaded) {
                if (u != null && u.getId() != null) {
                    users.put(u.getId(), u);
                }
            }
        }
        List<LinkedUserDto> out = new ArrayList<>(links.size());
        for (TelegramUserLinkEntity l : links) {
            User u = users.get(l.userId);
            String tgDisplay = ((l.telegramFirstName != null ? l.telegramFirstName : "") + " " +
                    (l.telegramLastName != null ? l.telegramLastName : "")).trim();
            out.add(new LinkedUserDto(
                    l.userId,
                    u != null ? u.getLogin() : null,
                    u != null ? u.getDisplayName() : null,
                    l.telegramUsername,
                    tgDisplay.isEmpty() ? null : tgDisplay,
                    l.blocked,
                    l.mutedUntil,
                    l.linkedAt
            ));
        }
        return out;
    }

    @DeleteMapping("/links/{userId}")
    public Map<String, Boolean> unlink(@PathVariable("userId") Long userId) {
        requireAdmin();
        return Map.of("unlinked", linkService.unlinkUser(userId));
    }
}
