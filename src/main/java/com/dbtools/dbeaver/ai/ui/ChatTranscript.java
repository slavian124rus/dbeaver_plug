package com.dbtools.dbeaver.ai.ui;

import java.util.ArrayList;
import java.util.List;
import org.eclipse.jface.resource.JFaceResources;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.ScrolledComposite;
import org.eclipse.swt.custom.StyleRange;
import org.eclipse.swt.custom.StyledText;
import org.eclipse.swt.dnd.Clipboard;
import org.eclipse.swt.dnd.TextTransfer;
import org.eclipse.swt.dnd.Transfer;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.Font;
import org.eclipse.swt.graphics.FontData;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Menu;
import org.eclipse.swt.widgets.MenuItem;
import org.eclipse.ui.PlatformUI;

/** Лента диалога с отдельными карточками и нативным выделением текста. */
final class ChatTranscript extends ScrolledComposite {
    private final Composite content;
    private final List<Card> cards = new ArrayList<>();
    private final Color assistantBackground;
    private final Color userBackground;
    private final Color codeBackground;
    private final Color accent;
    private final Color background;
    private final Color foreground;
    private final Font largeHeading;
    private final Font smallHeading;
    private boolean resizing;

    private record Card(Composite bubble, StyledText text, boolean user, int natural) {}

    ChatTranscript(Composite parent) {
        super(parent, SWT.V_SCROLL);
        var display = getDisplay();
        RGB rgb = display.getSystemColor(SWT.COLOR_LIST_BACKGROUND).getRGB();
        String theme = PlatformUI.getWorkbench().getThemeManager().getCurrentTheme().getId();
        boolean dark = rgb.red * 3 + rgb.green * 6 + rgb.blue < 1280
            || theme.toLowerCase(java.util.Locale.ROOT).contains("dark");
        background = color(dark ? 0x1c1e22 : 0xffffff);
        foreground = color(dark ? 0xe4e8eb : 0x232832);
        assistantBackground = color(dark ? 0x25272c : 0xf4f5f8);
        userBackground = color(dark ? 0x263c40 : 0xe2f1ee);
        codeBackground = color(dark ? 0x1b1e23 : 0xe7eaf0);
        accent = color(dark ? 0x94dcc8 : 0x176757);
        largeHeading = heading(4);
        smallHeading = heading(2);

        setExpandHorizontal(true);
        setExpandVertical(true);
        setBackground(background);
        content = new Composite(this, SWT.NONE);
        content.setBackground(background);
        GridLayout layout = new GridLayout(1, false);
        layout.marginWidth = 8;
        layout.marginHeight = 8;
        layout.verticalSpacing = 12;
        content.setLayout(layout);
        setContent(content);
        addListener(SWT.Resize, event -> resizeCards());
        addDisposeListener(event -> {
            assistantBackground.dispose();
            userBackground.dispose();
            codeBackground.dispose();
            accent.dispose();
            background.dispose();
            foreground.dispose();
            largeHeading.dispose();
            smallHeading.dispose();
        });
    }

    void clear() {
        for (Card card : cards) {
            card.bubble().dispose();
        }
        cards.clear();
        setMinHeight(0);
    }

    void add(String author, String markdown, boolean user) {
        Color surface = user ? userBackground : assistantBackground;
        Composite bubble = new Composite(content, SWT.NONE);
        bubble.setBackground(surface);
        GridLayout insets = new GridLayout(1, false);
        insets.marginWidth = 12;
        insets.marginHeight = 8;
        insets.verticalSpacing = 5;
        bubble.setLayout(insets);
        bubble.setLayoutData(new GridData(user ? SWT.END : SWT.BEGINNING, SWT.TOP, true, false));

        Label heading = new Label(bubble, SWT.NONE);
        heading.setFont(JFaceResources.getBannerFont());
        heading.setBackground(surface);
        heading.setForeground(user ? accent : foreground);
        heading.setText(author.replace("&", "&&"));
        heading.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));

        StyledText text = new StyledText(bubble, SWT.WRAP | SWT.MULTI | SWT.READ_ONLY);
        text.setBackground(surface);
        text.setForeground(foreground);
        text.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));
        text.setLineSpacing(3);
        text.setTabs(4);
        format(text, ChatMarkdown.parse(markdown));
        addCopyMenu(text, markdown);

        int natural = Math.max(145, text.computeSize(SWT.DEFAULT, SWT.DEFAULT).x + 28);
        cards.add(new Card(bubble, text, user, natural));
    }

    void finishUpdate() {
        resizeCards();
        getDisplay().asyncExec(() -> {
            if (!isDisposed()) {
                resizeCards();
                setOrigin(0, getMinHeight());
            }
        });
    }

    private void resizeCards() {
        int viewport = getClientArea().width;
        if (viewport <= 0 || resizing) {
            return;
        }
        resizing = true;
        try {
            for (Card card : cards) {
                int width = Math.min(card.natural(), Math.min(850, (int) (viewport * (card.user() ? .77 : .90))));
                ((GridData) card.bubble().getLayoutData()).widthHint = width;
                int bodyWidth = Math.max(32, width - 24);
                GridData data = (GridData) card.text().getLayoutData();
                card.text().setSize(bodyWidth, 1);
                data.heightHint = card.text().getLinePixel(card.text().getLineCount()) + 3;
            }
            content.layout(true, true);
            setMinHeight(content.computeSize(viewport, SWT.DEFAULT, true).y);
        } finally {
            resizing = false;
        }
    }

    private void format(StyledText text, ChatMarkdown.Document document) {
        text.setText(document.text());
        List<StyleRange> styles = new ArrayList<>();
        int index = 0;
        for (int lineIndex = 0; lineIndex < document.lines().size(); lineIndex++) {
            ChatMarkdown.Line line = document.lines().get(lineIndex);
            if (line.code()) {
                text.setLineBackground(lineIndex, 1, codeBackground);
                text.setLineIndent(lineIndex, 1, 8);
            } else if (line.quote()) {
                text.setLineIndent(lineIndex, 1, 12);
            }
            int pos = line.start();
            int end = pos + line.length();
            while (index < document.spans().size() && document.spans().get(index).start() < end) {
                ChatMarkdown.Span span = document.spans().get(index++);
                addStyle(styles, line, pos, span.start() - pos, 0);
                addStyle(styles, line, span.start(), span.length(), span.emphasis());
                pos = span.start() + span.length();
            }
            addStyle(styles, line, pos, end - pos, 0);
        }
        text.setStyleRanges(styles.toArray(StyleRange[]::new));
    }

    private void addStyle(List<StyleRange> result, ChatMarkdown.Line line, int start, int length, int emphasis) {
        if (length <= 0 || (emphasis == 0 && !line.code() && !line.quote() && line.heading() == 0)) {
            return;
        }
        boolean inline = (emphasis & ChatMarkdown.INLINE_CODE) != 0;
        boolean colored = line.caption() || line.quote() || (emphasis & ChatMarkdown.SQL_KEYWORD) != 0;
        boolean masked = (emphasis & ChatMarkdown.MASKED) != 0;
        StyleRange style = new StyleRange(start, length, colored ? accent : null,
            inline || masked ? codeBackground : null);
        if (line.heading() > 0) {
            style.font = line.heading() <= 2 ? largeHeading : smallHeading;
        } else if (inline || (line.code() && !line.caption())) {
            style.font = JFaceResources.getTextFont();
        }
        if ((emphasis & ChatMarkdown.BOLD) != 0 || line.caption()) {
            style.fontStyle |= SWT.BOLD;
        }
        if ((emphasis & ChatMarkdown.ITALIC) != 0 || line.quote()) {
            style.fontStyle |= SWT.ITALIC;
        }
        result.add(style);
    }

    private void addCopyMenu(StyledText text, String markdown) {
        Menu menu = new Menu(text);
        MenuItem selection = new MenuItem(menu, SWT.PUSH);
        selection.setText("Копировать выделенное");
        selection.addListener(SWT.Selection, event -> text.copy());
        MenuItem raw = new MenuItem(menu, SWT.PUSH);
        raw.setText("Копировать сообщение в Markdown");
        raw.addListener(SWT.Selection, event -> {
            if (!markdown.isEmpty()) {
                Clipboard clipboard = new Clipboard(getDisplay());
                try {
                    clipboard.setContents(new Object[] {markdown},
                        new Transfer[] {TextTransfer.getInstance()});
                } finally {
                    clipboard.dispose();
                }
            }
        });
        menu.addListener(SWT.Show, event -> selection.setEnabled(text.getSelectionCount() > 0));
        text.setMenu(menu);
    }

    private Color color(int value) {
        return new Color(getDisplay(), value >> 16, (value >> 8) & 255, value & 255);
    }

    private Font heading(int increase) {
        FontData base = JFaceResources.getDefaultFont().getFontData()[0];
        return new Font(getDisplay(), base.getName(), base.getHeight() + increase, SWT.BOLD);
    }
}
