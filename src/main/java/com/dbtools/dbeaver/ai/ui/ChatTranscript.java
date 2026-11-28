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
import org.eclipse.swt.widgets.Control;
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
    private final Color tableHeader;
    private final Color tableAlternate;
    private final Color tableGrid;
    private final Font largeHeading;
    private final Font smallHeading;
    private boolean resizing;

    private record Card(Composite bubble, List<Control> blocks, boolean user, int natural) {}

    ChatTranscript(Composite parent) {
        super(parent, SWT.V_SCROLL);
        boolean dark = isDark(getDisplay());
        background = color(dark ? 0x1c1e22 : 0xffffff);
        foreground = color(dark ? 0xe4e8eb : 0x232832);
        assistantBackground = color(dark ? 0x25272c : 0xf4f5f8);
        userBackground = color(dark ? 0x263c40 : 0xe2f1ee);
        codeBackground = color(dark ? 0x1b1e23 : 0xe7eaf0);
        accent = color(dark ? 0x94dcc8 : 0x176757);
        tableHeader = color(dark ? 0x354253 : 0xe1eaf3);
        tableAlternate = color(dark ? 0x292e36 : 0xf8fafc);
        tableGrid = color(dark ? 0x495464 : 0xcbd5df);
        largeHeading = heading(4);
        smallHeading = heading(2);

        setExpandHorizontal(true);
        setExpandVertical(true);
        setBackground(background);
        content = new Composite(this, SWT.NONE);
        content.setBackground(background);
        GridLayout layout = new GridLayout(1, false);
        layout.marginWidth = 10;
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
            tableHeader.dispose();
            tableAlternate.dispose();
            tableGrid.dispose();
            largeHeading.dispose();
            smallHeading.dispose();
        });
    }

    static boolean isDark(org.eclipse.swt.widgets.Display display) {
        RGB rgb = display.getSystemColor(SWT.COLOR_LIST_BACKGROUND).getRGB();
        String theme = PlatformUI.isWorkbenchRunning()
            ? PlatformUI.getWorkbench().getThemeManager().getCurrentTheme().getId() : "";
        return rgb.red * 3 + rgb.green * 6 + rgb.blue < 1280
            || theme.toLowerCase(java.util.Locale.ROOT).contains("dark");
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
        ((GridData) heading.getLayoutData()).horizontalIndent = 4;

        ChatMarkdown.Document document = ChatMarkdown.parse(markdown);
        List<Control> blocks = new ArrayList<>();
        if (document.tables().isEmpty()) {
            blocks.add(messageText(bubble, surface, document, markdown));
        } else {
            int from = 0;
            for (ChatMarkdown.Table table : document.tables()) {
                addTextSection(blocks, bubble, surface, document, from, table.beforeLine(), markdown);
                blocks.add(new ChatTable(bubble, surface, table, markdown));
                from = table.beforeLine();
            }
            addTextSection(blocks, bubble, surface, document, from, document.lines().size(), markdown);
        }
        int natural = 145;
        for (Control block : blocks) {
            int blockWidth = block instanceof ChatTable table ? table.preferredWidth()
                : block.computeSize(SWT.DEFAULT, SWT.DEFAULT).x;
            natural = Math.max(natural, blockWidth + 24);
        }
        cards.add(new Card(bubble, blocks, user, natural));
    }

    private void addTextSection(List<Control> blocks, Composite bubble, Color surface, ChatMarkdown.Document document,
                                int from, int to, String markdown) {
        if (to > from) {
            ChatMarkdown.Document section = document.section(from, to);
            int first = 0;
            int last = section.lines().size();
            while (first < last && section.lines().get(first).length() == 0) {
                first++;
            }
            while (last > first && section.lines().get(last - 1).length() == 0) {
                last--;
            }
            if (first < last) {
                blocks.add(messageText(bubble, surface, section.section(first, last), markdown));
            }
        }
    }

    private StyledText messageText(Composite parent, Color surface, ChatMarkdown.Document document, String markdown) {
        StyledText text = styledText(parent, surface);
        text.setMargins(4, 0, 4, 0);
        text.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));
        format(text, document);
        addCopyMenu(text, markdown);
        return text;
    }

    private StyledText styledText(Composite parent, Color surface) {
        StyledText text = new StyledText(parent, SWT.WRAP | SWT.MULTI | SWT.READ_ONLY);
        text.setBackground(surface);
        text.setForeground(foreground);
        text.setLineSpacing(3);
        text.setTabs(4);
        return text;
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
                for (Control block : card.blocks()) {
                    if (block instanceof ChatTable table) {
                        table.resizeTo(bodyWidth);
                    } else if (block instanceof StyledText text) {
                        sizeText(text, bodyWidth);
                    }
                }
            }
            content.layout(true, true);
            setMinHeight(content.computeSize(viewport, SWT.DEFAULT, true).y);
        } finally {
            resizing = false;
        }
    }

    private static void sizeText(StyledText text, int width) {
        text.setSize(width, 1);
        ((GridData) text.getLayoutData()).heightHint = text.getLinePixel(text.getLineCount())
            + text.getBottomMargin() + 3;
    }

    private final class ChatTable extends ScrolledComposite {
        private static final int MIN_COLUMN = 88;
        private final Composite grid;
        private final List<StyledText> cells = new ArrayList<>();
        private final int[] preferred;

        ChatTable(Composite parent, Color surface, ChatMarkdown.Table table, String markdown) {
            super(parent, SWT.H_SCROLL);
            setBackground(surface);
            setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));
            setExpandHorizontal(true);
            setExpandVertical(true);
            preferred = new int[table.alignments().size()];
            grid = new Composite(this, SWT.NONE);
            grid.setBackground(tableGrid);
            GridLayout columns = new GridLayout(preferred.length, false);
            columns.marginWidth = 1;
            columns.marginHeight = 1;
            columns.horizontalSpacing = 1;
            columns.verticalSpacing = 1;
            grid.setLayout(columns);
            setContent(grid);

            for (int row = 0; row < table.rows().size(); row++) {
                Color fill = row == 0 ? tableHeader : row % 2 == 0 ? tableAlternate : surface;
                for (int col = 0; col < preferred.length; col++) {
                    StyledText cell = styledText(grid, fill);
                    cell.setLayoutData(new GridData(SWT.FILL, SWT.FILL, false, false));
                    cell.setMargins(8, 4, 8, 4);
                    if (row == 0) {
                        cell.setFont(JFaceResources.getFontRegistry().getBold(JFaceResources.DEFAULT_FONT));
                    }
                    format(cell, ChatMarkdown.tableCell(table.rows().get(row).get(col)));
                    cell.setLineAlignment(0, 1, switch (table.alignments().get(col)) {
                        case LEFT -> SWT.LEFT;
                        case CENTER -> SWT.CENTER;
                        case RIGHT -> SWT.RIGHT;
                    });
                    addCopyMenu(cell, markdown);
                    int measured = cell.computeSize(SWT.DEFAULT, SWT.DEFAULT).x;
                    preferred[col] = Math.max(preferred[col], Math.max(MIN_COLUMN, Math.min(measured, 420)));
                    cells.add(cell);
                }
            }
        }

        int preferredWidth() {
            return java.util.Arrays.stream(preferred).sum() + preferred.length + 1;
        }

        void resizeTo(int width) {
            int borders = preferred.length + 1;
            int minWidth = MIN_COLUMN * preferred.length + borders;
            int target = Math.max(width, minWidth);
            int extra = target - minWidth;
            int weight = preferredWidth() - borders;
            int[] widths = new int[preferred.length];
            int prior = 0;
            int cumulative = 0;
            for (int i = 0; i < widths.length; i++) {
                cumulative += preferred[i];
                int allocated = (int) ((long) cumulative * extra / weight);
                widths[i] = MIN_COLUMN + allocated - prior;
                prior = allocated;
            }
            for (int i = 0; i < cells.size(); i++) {
                StyledText cell = cells.get(i);
                int cellWidth = widths[i % widths.length];
                ((GridData) cell.getLayoutData()).widthHint = cellWidth;
                sizeText(cell, cellWidth);
            }
            int height = grid.computeSize(target, SWT.DEFAULT, true).y;
            setMinSize(target, height);
            ((GridData) getLayoutData()).heightHint = height + (width < minWidth ? getHorizontalBar().getSize().y : 0);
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
