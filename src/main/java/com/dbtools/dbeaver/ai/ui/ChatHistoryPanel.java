package com.dbtools.dbeaver.ai.ui;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import org.eclipse.jface.resource.JFaceResources;
import org.eclipse.swt.SWT;
import org.eclipse.swt.accessibility.AccessibleAdapter;
import org.eclipse.swt.accessibility.AccessibleEvent;
import org.eclipse.swt.custom.ScrolledComposite;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Text;
import com.dbtools.dbeaver.ai.net.ChatHistory.Dialog;
import com.dbtools.dbeaver.ai.net.ChatMessage;

/** Поиск и карточки локальных диалогов в порядке последней активности. */
final class ChatHistoryPanel extends Composite {
    private static final int PAGE_SIZE = 30;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.forLanguageTag("ru"));
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    private final Consumer<Dialog> open;
    private final Text search;
    private final Label resultCount;
    private final ScrolledComposite viewport;
    private final Composite cards;
    private final Color canvas;
    private final Color surface;
    private final Color selectedSurface;
    private final Color border;
    private final Color ink;
    private final Color muted;
    private final Color accent;
    private final Map<Dialog, Button> openButtons = new LinkedHashMap<>();
    private List<Dialog> dialogs = List.of();
    private List<Dialog> matches = List.of();
    private Dialog active;
    private Predicate<Dialog> pending = dialog -> false;
    private int limit = PAGE_SIZE;

    ChatHistoryPanel(Composite parent, Consumer<Dialog> open) {
        super(parent, SWT.NONE);
        this.open = open;
        setLayout(layout(1, 0, 0, 8));
        boolean dark = ChatTranscript.isDark(getDisplay());
        canvas = color(dark ? 0x1c1e22 : 0xf2f5f8);
        surface = color(dark ? 0x25272c : 0xffffff);
        selectedSurface = color(dark ? 0x213734 : 0xeef8f5);
        border = color(dark ? 0x414750 : 0xd8e0e9);
        ink = color(dark ? 0xe4e8eb : 0x232832);
        muted = color(dark ? 0xaeb9c6 : 0x526173);
        accent = color(dark ? 0x94dcc8 : 0x176757);
        addDisposeListener(event -> List.of(canvas, surface, selectedSurface, border, ink, muted, accent)
            .forEach(Color::dispose));

        search = new Text(this, SWT.SEARCH | SWT.ICON_SEARCH | SWT.ICON_CANCEL | SWT.BORDER);
        search.setMessage("Поиск по переписке и агентам");
        search.setLayoutData(fill());
        resultCount = new Label(this, SWT.NONE);
        resultCount.setLayoutData(fill());

        viewport = new ScrolledComposite(this, SWT.V_SCROLL);
        viewport.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        viewport.setBackground(canvas);
        viewport.setExpandHorizontal(true);
        viewport.setExpandVertical(true);
        viewport.setShowFocusedControl(true);
        cards = new Composite(viewport, SWT.NONE);
        cards.setBackground(canvas);
        cards.setLayout(layout(1, 8, 8, 7));
        viewport.setContent(cards);
        viewport.addListener(SWT.Resize, event -> resizeCards());

        search.addModifyListener(event -> {
            limit = PAGE_SIZE;
            refresh(true);
        });
        search.addListener(SWT.DefaultSelection, event -> {
            if (event.detail == SWT.ICON_CANCEL) {
                search.setText("");
            } else if (!matches.isEmpty()) {
                open.accept(matches.get(0));
            }
        });
    }

    void showDialogs(List<Dialog> values, Dialog current, Predicate<Dialog> isPending) {
        dialogs = List.copyOf(values);
        active = current;
        pending = isPending;
        refresh(false);
    }

    void focusSearch() {
        search.setFocus();
    }

    private void refresh(boolean resetScroll) {
        Point origin = viewport.getOrigin();
        Control focused = getDisplay().getFocusControl();
        Dialog focusedDialog = openButtons.entrySet().stream().filter(entry -> entry.getValue() == focused)
            .map(Map.Entry::getKey).findFirst().orElse(null);
        String query = search.getText().strip();
        Pattern pattern = query.isEmpty() ? null
            : Pattern.compile(query, Pattern.LITERAL | Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        matches = dialogs.stream()
            .filter(dialog -> pattern == null || pattern.matcher(dialog.agentName()).find()
                || (dialog.messageCount() == 0 && pattern.matcher(dialog.title()).find())
                || dialog.messages().stream().anyMatch(message -> pattern.matcher(message.getContent()).find()))
            .sorted(Comparator.comparing(Dialog::updated).reversed()).toList();
        resultCount.setText(count(matches.size(), "диалог", "диалога", "диалогов"));
        openButtons.clear();
        cards.setRedraw(false);
        try {
            for (Control previous : cards.getChildren()) {
                previous.dispose();
            }
            if (matches.isEmpty()) {
                label(cards, canvas, muted,
                    query.isEmpty() ? "Здесь появятся ваши диалоги." : "По этому запросу ничего не найдено.", true);
            }
            ZoneId zone = ZoneId.systemDefault();
            LocalDate today = LocalDate.now(zone);
            LocalDate yesterday = today.minusDays(1);
            LocalDate lastGroup = null;
            for (Dialog dialog : matches.subList(0, Math.min(limit, matches.size()))) {
                var updated = dialog.updated().atZone(zone);
                LocalDate day = updated.toLocalDate();
                if (!day.equals(lastGroup)) {
                    String heading = day.equals(today) ? "Сегодня" : day.equals(yesterday) ? "Вчера" : DATE.format(day);
                    Label group = label(cards, canvas, ink, heading, false);
                    group.setFont(JFaceResources.getHeaderFont());
                    lastGroup = day;
                }
                addCard(dialog, TIME.format(updated));
            }
            if (matches.size() > limit) {
                Button more = new Button(cards, SWT.PUSH);
                more.setText("Показать ещё");
                more.setLayoutData(new GridData(SWT.CENTER, SWT.CENTER, true, false));
                more.addListener(SWT.Selection, event -> {
                    int firstNew = limit;
                    limit += PAGE_SIZE;
                    refresh(false);
                    Button next = openButtons.get(matches.get(firstNew));
                    if (next != null) {
                        next.setFocus();
                    }
                });
            }
            resizeCards();
            viewport.setOrigin(resetScroll ? new Point(0, 0) : origin);
            if (openButtons.containsKey(focusedDialog)) {
                openButtons.get(focusedDialog).setFocus();
            }
        } finally {
            cards.setRedraw(true);
        }
    }

    private void addCard(Dialog dialog, String time) {
        boolean current = dialog == active;
        Color background = current ? selectedSurface : surface;
        Composite frame = new Composite(cards, SWT.NONE);
        frame.setLayoutData(fill());
        frame.setBackground(current ? accent : border);
        GridLayout outline = layout(1, 1, 1, 0);
        outline.marginLeft = current ? 2 : 0;
        frame.setLayout(outline);

        Composite card = new Composite(frame, SWT.NONE);
        card.setLayoutData(fill());
        card.setBackground(background);
        card.setLayout(layout(2, 10, 7, 4));
        String caption = dialog.title();
        Label title = label(card, background, ink, caption, true);
        title.setFont(JFaceResources.getFontRegistry().getBold(JFaceResources.DEFAULT_FONT));
        title.setToolTipText(caption);
        Button button = new Button(card, SWT.PUSH);
        button.setText("Открыть");
        button.setLayoutData(new GridData(SWT.END, SWT.TOP, false, false));
        button.getAccessible().addAccessibleListener(new AccessibleAdapter() {
            @Override
            public void getName(AccessibleEvent event) {
                event.result = "Открыть диалог «" + caption + "»";
            }
        });
        button.addListener(SWT.Selection, event -> open.accept(dialog));
        openButtons.put(dialog, button);

        String preview = preview(dialog.lastMessage(), caption);
        if (!preview.isBlank()) {
            span(label(card, background, ink, preview, true));
        }
        String details = dialog.agentName() + "  ·  " + time + "  ·  "
            + count(dialog.messageCount(), "сообщение", "сообщения", "сообщений");
        boolean running = pending.test(dialog);
        if (running || current) {
            details += running ? "  ·  В работе" : "  ·  Текущий диалог";
        }
        span(label(card, background, current || running ? accent : muted, details, true));

        frame.addListener(SWT.MouseUp, event -> select(event.button, dialog));
        card.addListener(SWT.MouseUp, event -> select(event.button, dialog));
        for (Control control : card.getChildren()) {
            if (control instanceof Label) {
                control.addListener(SWT.MouseUp, event -> select(event.button, dialog));
            }
        }
    }

    private void select(int mouseButton, Dialog dialog) {
        if (mouseButton == 1) {
            open.accept(dialog);
        }
    }

    private static String preview(ChatMessage message, String title) {
        if (message == null) {
            return "";
        }
        String raw = message.getContent().stripLeading();
        int end = Math.min(180, raw.length());
        if (end < raw.length() && Character.isHighSurrogate(raw.charAt(end - 1))) {
            end--;
        }
        String snippet = ChatMarkdown.parse(raw.substring(0, end)).text().replaceAll("\\s+", " ").strip();
        if (snippet.isBlank() || snippet.equals(title)) {
            return "";
        }
        String author = ChatMessage.USER.equals(message.getRole()) ? "Вы" : "Ответ";
        return author + "  ·  " + snippet + (end < raw.length() ? "…" : "");
    }

    private void resizeCards() {
        int width = viewport.getClientArea().width;
        if (width > 0) {
            viewport.setMinHeight(cards.computeSize(width, SWT.DEFAULT, true).y);
            cards.layout(true, true);
        }
    }

    private static String count(int count, String one, String few, String many) {
        int last = count % 10;
        int lastTwo = count % 100;
        String noun = lastTwo >= 11 && lastTwo <= 14 ? many : last == 1 ? one : last >= 2 && last <= 4 ? few : many;
        return count + " " + noun;
    }

    private Color color(int value) {
        return new Color(getDisplay(), value >> 16, value >> 8 & 255, value & 255);
    }

    private static Label label(Composite parent, Color background, Color foreground, String text, boolean wrap) {
        Label label = new Label(parent, wrap ? SWT.WRAP : SWT.NONE);
        label.setBackground(background);
        label.setForeground(foreground);
        label.setText(text.replace("&", "&&"));
        label.setLayoutData(fill());
        return label;
    }

    private static void span(Label label) {
        ((GridData) label.getLayoutData()).horizontalSpan = 2;
    }

    private static GridData fill() {
        return new GridData(SWT.FILL, SWT.TOP, true, false);
    }

    private static GridLayout layout(int columns, int horizontal, int vertical, int spacing) {
        GridLayout layout = new GridLayout(columns, false);
        layout.marginWidth = horizontal;
        layout.marginHeight = vertical;
        layout.verticalSpacing = spacing;
        return layout;
    }
}
