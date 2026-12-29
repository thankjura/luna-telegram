package ru.slie.luna.plugins.telegram.bot;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ru.slie.luna.issue.IssueManager;
import ru.slie.luna.issue.MutableIssue;
import ru.slie.luna.issue.TransitionService;
import ru.slie.luna.issue.comment.Comment;
import ru.slie.luna.issue.comment.CommentManager;
import ru.slie.luna.issue.workflow.action.WorkflowAction;
import ru.slie.luna.locale.I18nResolver;
import ru.slie.luna.notification.channel.NotificationRecipientScope;
import ru.slie.luna.permission.PermissionKey;
import ru.slie.luna.permission.PermissionManager;
import ru.slie.luna.plugins.telegram.bot.TelegramModels.*;
import ru.slie.luna.plugins.telegram.db.TelegramMessageLinkEntity;
import ru.slie.luna.plugins.telegram.db.TelegramUserLinkEntity;
import ru.slie.luna.plugins.telegram.service.TelegramConfigService;
import ru.slie.luna.plugins.telegram.service.TelegramUserLinkService;
import ru.slie.luna.security.AuthenticationContext;
import ru.slie.luna.system.ApplicationProperties;
import ru.slie.luna.user.User;
import ru.slie.luna.user.UserManager;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TelegramUpdateProcessorTest {
    private TelegramUserLinkService linkService;
    private TelegramBotClient botClient;
    private UserManager userManager;
    private IssueManager issueManager;
    private CommentManager commentManager;
    private TransitionService transitionService;
    private PermissionManager permManager;
    private AuthenticationContext authContext;
    private TelegramUpdateProcessor processor;
    private TelegramClientConfig clientCfg;
    private TelegramConfigService.ConfigSnapshot cfg;
    private User user;
    private MutableIssue issue;

    @BeforeEach
    void setUp() {
        linkService = mock(TelegramUserLinkService.class);
        botClient = mock(TelegramBotClient.class);
        userManager = mock(UserManager.class);
        issueManager = mock(IssueManager.class);
        commentManager = mock(CommentManager.class);
        transitionService = mock(TransitionService.class);
        permManager = mock(PermissionManager.class);
        authContext = mock(AuthenticationContext.class);
        ApplicationProperties appProps = mock(ApplicationProperties.class);
        when(appProps.getBaseUrl()).thenReturn("https://luna.test");
        I18nResolver i18n = mock(I18nResolver.class);
        when(i18n.getLocale()).thenReturn(Locale.ENGLISH);
        when(i18n.getText(any(Locale.class), anyString())).thenAnswer(inv -> inv.getArgument(1));
        when(i18n.getText(any(Locale.class), anyString(), any(Object[].class))).thenAnswer(inv -> inv.getArgument(1));

        clientCfg = new TelegramClientConfig("tok", null, "NONE", null, null, null, null);
        cfg = new TelegramConfigService.ConfigSnapshot(
                true, true, "luna_bot", "Luna", null, "NONE", null, null, null, false,
                NotificationRecipientScope.PERSONAL, 5, 10, true, true, 0L);

        processor = new TelegramUpdateProcessor(
                mock(TelegramConfigService.class), linkService, botClient, userManager,
                issueManager, commentManager, transitionService, permManager, authContext, appProps, i18n);

        user = mock(User.class);
        when(user.getId()).thenReturn(10L);
        when(user.isActive()).thenReturn(true);
        when(user.getDisplayName()).thenReturn("Ivan");
        when(user.getLocale()).thenReturn(Locale.ENGLISH);
        when(userManager.getById(10L)).thenReturn(Optional.of(user));

        issue = mock(MutableIssue.class);
        when(issue.getId()).thenReturn(50L);
        when(issue.getKey()).thenReturn("PRJ-50");
        when(issueManager.getById(50L)).thenReturn(Optional.of(issue));
    }

    @Test
    void startWithTokenLinksAccountAndSendsWelcome() throws Exception {
        TelegramUserLinkEntity link = new TelegramUserLinkEntity();
        link.userId = 10L; link.chatId = 100L;
        when(linkService.completeLink(eq("abc123"), eq(100L), any())).thenReturn(Optional.of(link));

        TelegramMessage msg = new TelegramMessage(1L, new TelegramUser(77L, false, "I", null, "ivan", "ru"),
                new TelegramChat(100L, "private", "ivan", "I", null), "/start abc123", null);
        processor.process(new TelegramUpdate(1L, msg, null), clientCfg, cfg);

        verify(linkService).completeLink(eq("abc123"), eq(100L), any());
        verify(botClient).sendMessage(eq(clientCfg), eq(100L), anyString(), isNull(), isNull());
    }

    @Test
    void replyCreatesThreadedCommentWhenPermitted() throws Exception {
        TelegramUserLinkEntity link = new TelegramUserLinkEntity();
        link.userId = 10L; link.chatId = 100L;
        when(linkService.getByChatId(100L)).thenReturn(Optional.of(link));

        TelegramMessageLinkEntity msgLink = new TelegramMessageLinkEntity();
        msgLink.issueId = 50L; msgLink.issueKey = "PRJ-50"; msgLink.commentId = 88L;
        when(linkService.findMessageLink(100L, 42L)).thenReturn(Optional.of(msgLink));
        when(permManager.hasPermission(PermissionKey.BROWSE_PROJECT, user, issue)).thenReturn(true);
        when(permManager.hasPermission(PermissionKey.CREATE_COMMENTS, user, issue)).thenReturn(true);

        Comment created = mock(Comment.class);
        when(created.getId()).thenReturn(99L);
        when(commentManager.create(user, issue, "My reply", 88L, true, true)).thenReturn(created);
        when(botClient.sendMessage(eq(clientCfg), eq(100L), anyString(), isNull(), eq(43L)))
                .thenReturn(new SendMessageResult(44L, null));

        TelegramMessage replied = new TelegramMessage(42L, null, new TelegramChat(100L, "private", null, null, null), "orig", null);
        TelegramMessage reply = new TelegramMessage(43L, new TelegramUser(77L, false, "I", null, "ivan", "en"),
                new TelegramChat(100L, "private", null, null, null), "My reply", replied);
        processor.process(new TelegramUpdate(2L, reply, null), clientCfg, cfg);

        verify(commentManager).create(user, issue, "My reply", 88L, true, true);
        verify(linkService).recordMessageLink(100L, 44L, 50L, "PRJ-50", 99L);
    }

    @Test
    void executesScreenlessTransitionAndRejectsTransitionWithRequiredFields() throws Exception {
        TelegramUserLinkEntity link = new TelegramUserLinkEntity();
        link.userId = 10L; link.chatId = 100L;
        when(linkService.getByChatId(100L)).thenReturn(Optional.of(link));
        when(permManager.hasPermission(PermissionKey.BROWSE_PROJECT, user, issue)).thenReturn(true);
        when(permManager.hasPermission(PermissionKey.TRANSITION_ISSUES, user, issue)).thenReturn(true);

        WorkflowAction simple = mock(WorkflowAction.class);
        when(simple.getId()).thenReturn(5);
        when(simple.getName()).thenReturn("Start");
        when(simple.getScreenId()).thenReturn(null);
        when(transitionService.getAvailableAction(user, issue, 5)).thenReturn(Optional.of(simple));
        when(transitionService.getRequiredFields(user, issue, 5)).thenReturn(Set.of());

        TelegramMessage orig = new TelegramMessage(42L, null, new TelegramChat(100L, "private", null, null, null), "issue", null);
        TelegramCallbackQuery cbSimple = new TelegramCallbackQuery("q1", new TelegramUser(77L, false, "I", null, "ivan", "en"), orig, "st:do:50:5");
        processor.process(new TelegramUpdate(3L, null, cbSimple), clientCfg, cfg);
        verify(transitionService).transitIssue(user, issue, 5);

        WorkflowAction withScreen = mock(WorkflowAction.class);
        when(withScreen.getId()).thenReturn(6);
        when(withScreen.getName()).thenReturn("Resolve");
        when(withScreen.getScreenId()).thenReturn(99L);
        when(transitionService.getAvailableAction(user, issue, 6)).thenReturn(Optional.of(withScreen));

        TelegramCallbackQuery cbScreen = new TelegramCallbackQuery("q2", new TelegramUser(77L, false, "I", null, "ivan", "en"), orig, "st:do:50:6");
        processor.process(new TelegramUpdate(4L, null, cbScreen), clientCfg, cfg);
        verify(transitionService, never()).transitIssue(user, issue, 6);
        verify(botClient).answerCallbackQuery(eq(clientCfg), eq("q2"), eq("tg.bot.transition_needs_fields"), eq(true));
    }

    @Test
    void backButtonRestoresViewUrlForPublicHostAndOmitsItForLocalhost() throws Exception {
        TelegramUserLinkEntity link = new TelegramUserLinkEntity();
        link.userId = 10L; link.chatId = 100L;
        when(linkService.getByChatId(100L)).thenReturn(Optional.of(link));
        TelegramMessage orig = new TelegramMessage(42L, null, new TelegramChat(100L, "private", null, null, null), "issue", null);
        TelegramCallbackQuery cbBack = new TelegramCallbackQuery("q3", new TelegramUser(77L, false, "I", null, "ivan", "en"), orig, "st:back:50");

        processor.process(new TelegramUpdate(5L, null, cbBack), clientCfg, cfg);
        verify(botClient).editMessageReplyMarkup(eq(clientCfg), eq(100L), eq(42L), argThat(markup -> {
            List<InlineKeyboardButton> row = markup.inlineKeyboard().getFirst();
            return row.size() == 2
                    && "https://luna.test/view/PRJ-50".equals(row.getFirst().url())
                    && "st:list:50".equals(row.get(1).callbackData());
        }));

        ApplicationProperties localProps = mock(ApplicationProperties.class);
        when(localProps.getBaseUrl()).thenReturn("http://localhost:8081");
        I18nResolver i18n = mock(I18nResolver.class);
        when(i18n.getLocale()).thenReturn(Locale.ENGLISH);
        when(i18n.getText(any(Locale.class), anyString())).thenAnswer(inv -> inv.getArgument(1));
        TelegramUpdateProcessor localProcessor = new TelegramUpdateProcessor(
                mock(TelegramConfigService.class), linkService, botClient, userManager,
                issueManager, commentManager, transitionService, permManager, authContext, localProps, i18n);

        clearInvocations(botClient);
        localProcessor.process(new TelegramUpdate(6L, null, cbBack), clientCfg, cfg);
        verify(botClient).editMessageReplyMarkup(eq(clientCfg), eq(100L), eq(42L), argThat(markup -> {
            List<InlineKeyboardButton> row = markup.inlineKeyboard().getFirst();
            return row.size() == 1 && "st:list:50".equals(row.getFirst().callbackData());
        }));
    }
}
