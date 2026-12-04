package com.ootruffle.clientmetics.render;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/**
 * The plain version of {@link Notice} (when PolyCompose can't draw it): a wrapped,
 * multi-line message with a yes and a no button, the same as ClientTag's. The buttons only work
 * after a delay, so the message gets read, and Escape doesn't close it.
 */
public final class TermsNoticeScreen extends net.minecraft.client.gui.screens.Screen implements Notice.Screen {

    private static final int MARGIN = 10;
    /** The gap above the buttons, and the buttons. */
    private static final int BUTTONS = 40;
    private static final float MIN_SCALE = 0.5f;

    private final String message;
    private final String yes;
    private final String no;
    private final Consumer<Boolean> onAnswer;
    private final long readyAt;
    private final List<Button> buttons = new ArrayList<>(2);
    private List<FormattedCharSequence> lines = new ArrayList<>();
    /** How much the text is shrunk to fit (see {@link #init()}). */
    private float scale = 1f;

    public TermsNoticeScreen(String title, String message, String yes, String no, int delaySeconds, Consumer<Boolean> onAnswer) {
        super(Component.literal(title));
        this.message = message;
        this.yes = yes;
        this.no = no;
        this.onAnswer = onAnswer;
        this.readyAt = System.currentTimeMillis() + delaySeconds * 1000L;
    }

    @Override
    protected void init() {
        // Shrink the text until it fits above the buttons (GUI scale Large, small windows), down
        // to half size; past that the window is too small to read it anyway.
        scale = 1f;
        while (true) {
            lines = wrap(Math.round(Math.min(width - 40, 360) / scale));
            if (textHeight() * scale <= height - MARGIN * 2 - BUTTONS || scale <= MIN_SCALE) {
                break;
            }
            scale = Math.max(MIN_SCALE, scale * 0.9f);
        }
        buttons.clear();
        final int y = Math.min(height - MARGIN - 20, Math.round(textTop() + textHeight() * scale) + 10);
        buttons.add(addRenderableWidget(Button.builder(Component.literal(yes), b -> answer(true))
                .bounds(width / 2 - 155, y, 150, 20).build()));
        buttons.add(addRenderableWidget(Button.builder(Component.literal(no), b -> answer(false))
                .bounds(width / 2 + 5, y, 150, 20).build()));
        tick();
    }

    private List<FormattedCharSequence> wrap(int wrapWidth) {
        final List<FormattedCharSequence> out = new ArrayList<>();
        for (String paragraph : message.split("\n", -1)) {
            if (paragraph.isEmpty()) {
                out.add(FormattedCharSequence.EMPTY);
            } else {
                out.addAll(font.split(Component.literal(paragraph), wrapWidth));
            }
        }
        return out;
    }

    /** The title and message, unscaled. */
    private int textHeight() {
        return 20 + lines.size() * (font.lineHeight + 1);
    }

    @Override
    public void tick() {
        final boolean ready = System.currentTimeMillis() >= readyAt;
        for (Button button : buttons) {
            button.active = ready;
        }
    }

    private void answer(boolean picked) {
        if (System.currentTimeMillis() >= readyAt) {
            onAnswer.accept(picked);
        }
    }

    @Override
    public boolean shouldCloseOnEsc() {
        // No Escape: the question has to be answered.
        return false;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTicks) {
        graphics.pose().pushMatrix();
        graphics.pose().translate(width / 2f, textTop());
        graphics.pose().scale(scale, scale);
        int y = 0;
        graphics.centeredText(font, title, 0, y, 0xFFFFFFFF);
        y += 20;
        for (FormattedCharSequence line : lines) {
            graphics.centeredText(font, line, 0, y, 0xFFD0D0D0);
            y += font.lineHeight + 1;
        }
        graphics.pose().popMatrix();
        super.extractRenderState(graphics, mouseX, mouseY, partialTicks);
    }

    /** Centres the text and buttons together, or starts at the top margin if they don't fit. */
    private int textTop() {
        final int total = Math.round(textHeight() * scale) + BUTTONS;
        return Math.max(MARGIN, (height - total) / 2);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

}
