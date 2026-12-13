/**
 * Copyright 2013- Mark C. Slee, Heron Arts LLC
 *
 * This file is part of the LX Studio software library. By using
 * LX, you agree to the terms of the LX Studio Software License
 * and Distribution Agreement, available at: http://lx.studio/license
 *
 * Please note that the LX license is not open-source. The license
 * allows for free, non-commercial use.
 *
 * HERON ARTS MAKES NO WARRANTY, EXPRESS, IMPLIED, STATUTORY, OR
 * OTHERWISE, AND SPECIFICALLY DISCLAIMS ANY WARRANTY OF
 * MERCHANTABILITY, NON-INFRINGEMENT, OR FITNESS FOR A PARTICULAR
 * PURPOSE, WITH RESPECT TO THE SOFTWARE.
 *
 * @author Mark C. Slee <mark@heronarts.com>
 */

package heronarts.glx.ui;

import heronarts.glx.GLX;
import heronarts.glx.WindowEngine;
import heronarts.glx.WindowEngine.MouseCursor;
import heronarts.glx.View;
import heronarts.glx.event.GamepadEvent;
import heronarts.glx.event.KeyEvent;
import heronarts.glx.event.MouseEvent;
import heronarts.glx.ui.component.UIContextMenu;
import heronarts.glx.ui.component.UILabel;
import heronarts.glx.ui.vg.VGraphics;
import heronarts.lx.LX;
import heronarts.lx.LXComponent;
import heronarts.lx.LXLoopTask;
import heronarts.lx.LXMappingEngine;
import heronarts.lx.midi.LXMidiEngine;
import heronarts.lx.midi.LXMidiMapping;
import heronarts.lx.modulation.LXModulationEngine;
import heronarts.lx.modulation.LXParameterModulation;
import heronarts.lx.parameter.BooleanParameter;
import heronarts.lx.parameter.LXNormalizedParameter;
import heronarts.lx.parameter.LXParameter;
import heronarts.lx.parameter.MutableParameter;
import heronarts.lx.parameter.StringParameter;
import heronarts.lx.utils.LXUtils;

import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.lwjgl.bgfx.BGFX.*;


/**
 * Top-level container for all overlay UI elements.
 */
public class UI {

  public enum Window {
    MAIN,
    ALT;
  }

  private static UI instance = null;

  Window focusedWindow = Window.MAIN;

  public class UIRoot extends UIObject implements UIContainer {

    private final WindowEngine.Window window;

    public final StringParameter contextualHelpText =
      new StringParameter("Contextual Help")
      .setDescription("Parameter for contextual help messages in the bottom bar");

    private final View viewClear;
    private final View view2d;

    // Redraw may be called from any thread
    private final AtomicBoolean redrawFlag = new AtomicBoolean(true);

    private UIRoot(WindowEngine.Window window) {
      this.ui = UI.this;
      this.window = window;

      this.viewClear = new View(this.ui.lx, this.window);
      this.viewClear.setClearColor(0x000000ff);
      this.viewClear.setScreenOrtho();

      this.view2d = new View(this.ui.lx, this.window);
      this.view2d.setClearFlags(BGFX_CLEAR_DEPTH | BGFX_CLEAR_STENCIL);
      this.view2d.setClearColor(0);
      this.view2d.setScreenOrtho();
    }

    protected void resize() {
      this.viewClear.setRect(
        0,
        0,
        this.window.getFrameBufferWidth(),
        this.window.getFrameBufferHeight()
      );
      this.viewClear.setScreenOrtho();

      this.view2d.setRect(
        0,
        0,
        this.window.getFrameBufferWidth(),
        this.window.getFrameBufferHeight()
      );
      this.view2d.setScreenOrtho();

    }

    /**
     * Returns the width of the UI, in UI-domain pixels
     *
     * @return UI width, in UI-coordinate space
     */
    @Override
    public float getWidth() {
      return this.window.getUIWidth();
    }

    /**
     * Returns the height of the UI, in UI-domain pixels
     *
     * @return UI height, in UI-coordinate space
     */
    @Override
    public float getHeight() {
      return this.window.getUIHeight();
    }

    @Override
    public UIObject getContentTarget() {
      return this;
    }

    @Override
    public float getContentWidth() {
      return getWidth();
    }

    @Override
    public float getContentHeight() {
      return getHeight();
    }

    private boolean isErrorDialog(UI2dComponent component) {
      if (component instanceof UIDialogBox) {
        return ((UIDialogBox) component).isError();
      }
      return false;
    }

    @Override
    void mousePressed(MouseEvent mouseEvent, float mx, float my) {
      // If a drop or context menu is open, we'll want to close it on mouse-press
      // unless the mouse-press is within the context menu itself
      contextOverlay.mousePressed = false;
      contextOverlay.hideOnMousePress = (contextOverlay.overlayContent != null);
      dropMenuOverlay.mousePressed = false;
      dropMenuOverlay.hideOnMousePress = (dropMenuOverlay.overlayContent != null);

      super.mousePressed(mouseEvent, mx, my);

      if (dropMenuOverlay.hideOnMousePress) {
        // Catch clicks on an open drop menu *within* a context overlay, in this case
        // the click will have closed the drop menu itself if appropriate, and we don't
        // want to hide the containing context overlay
        if (!dropMenuOverlay.mousePressed) {
          hideDropMenu();
        }
      } else if (contextOverlay.hideOnMousePress && !contextOverlay.mousePressed && !isErrorDialog(contextOverlay.overlayContent)) {
        hideContextOverlay();
      }

    }

    @Override
    protected void onKeyPressed(KeyEvent keyEvent, char keyChar, int keyCode) {
      if (topLevelKeyEventHandler != null) {
        topLevelKeyEventHandler.onKeyPressed(keyEvent, keyChar, keyCode);
      }
      if (!keyEvent.isConsumed()) {
        if (keyCode == KeyEvent.VK_Z && (keyEvent.isMetaDown() || keyEvent.isControlDown())) {
          if (keyEvent.isShiftDown()) {
            lx.command.redo();
          } else {
            lx.command.undo();
          }
        } else if (keyCode == KeyEvent.VK_TAB) {
          if (keyEvent.isShiftDown()) {
            focusPrev(keyEvent);
          } else {
            focusNext(keyEvent);
          }
        } else if (keyCode == KeyEvent.VK_ESCAPE) {
          hideContextOverlay();
        }
      }
    }

    @Override
    protected void onKeyReleased(KeyEvent keyEvent, char keyChar, int keyCode) {
      if (topLevelKeyEventHandler != null) {
        topLevelKeyEventHandler.onKeyReleased(keyEvent, keyChar, keyCode);
      }
    }

    @Override
    protected void onGamepadButtonPressed(GamepadEvent gamepadEvent, int button) {
      if (topLevelKeyEventHandler != null) {
        topLevelKeyEventHandler.onGamepadButtonPressed(gamepadEvent, button);
      }
    }

    @Override
    protected void onGamepadButtonReleased(GamepadEvent gamepadEvent, int button) {
      if (topLevelKeyEventHandler != null) {
        topLevelKeyEventHandler.onGamepadButtonReleased(gamepadEvent, button);
      }
    }

    @Override
    protected void onGamepadAxisChanged(GamepadEvent gamepadEvent, int axis, float value) {
      if (topLevelKeyEventHandler != null) {
        topLevelKeyEventHandler.onGamepadAxisChanged(gamepadEvent, axis, value);
      }
    }

    private void redraw() {
      for (UIObject child : this.mutableChildren) {
        if (child instanceof UI2dComponent) {
          ((UI2dComponent) child).redraw();
        }
      }
    }

    private UIObject findCurrentFocus() {
      UIObject currentFocus = this;
      while (currentFocus.focusedChild != null) {
        currentFocus = currentFocus.focusedChild;
      }
      return currentFocus;
    }

    private UIObject findNextFocusable() {
      // Identify the deepest focused object
      UIObject focus = findCurrentFocus();

      // Check if it has a child that is eligible for focus
      UIObject focusableChild = findNextFocusableChild(focus, 0);
      if (focusableChild != null) {
        return focusableChild;
      }

      // Work up the tree, trying siblings at each level
      while (focus.parent != null) {
        int focusIndex = focus.parent.mutableChildren.indexOf(focus);
        focusableChild = findNextFocusableChild(focus.parent, focusIndex + 1);
        if (focusableChild != null) {
          return focusableChild;
        }
        focus = focus.parent;
      }

      // We ran out! Loop around from the front...
      return findNextFocusableChild(this, 0);
    }

    private UIObject findNextFocusableChild(UIObject focus, int startIndex) {
      for (int i = startIndex; i < focus.mutableChildren.size(); ++i) {
        UIObject child = focus.mutableChildren.get(i);
        if (child.isVisible()) {
          if (child instanceof UITabFocus) {
            return child;
          }
          UIObject recurse = findNextFocusableChild(child, 0);
          if (recurse != null) {
            return recurse;
          }
        }
      }
      return null;
    }

    private UIObject findPrevFocusable() {
      // Identify the deepest focused object
      UIObject focus = findCurrentFocus();

      // Check its previous siblings, depth-first
      while (focus.parent != null) {
        int focusIndex = focus.parent.mutableChildren.indexOf(focus);
        UIObject focusableChild = findPrevFocusableChild(focus.parent, focusIndex - 1);
        if (focusableChild != null) {
          return focusableChild;
        }
        if (focus.parent instanceof UITabFocus) {
          return focus.parent;
        }
        focus = focus.parent;
      }

      // We failed! Wrap around to the end
      return findPrevFocusableChild(this, this.mutableChildren.size() - 1);
    }

    private UIObject findPrevFocusableChild(UIObject focus, int startIndex) {
      for (int i = startIndex; i >= 0; --i) {
        UIObject child = focus.mutableChildren.get(i);
        if (child.isVisible()) {
          UIObject recurse = findPrevFocusableChild(child, child.mutableChildren.size() - 1);
          if (recurse != null) {
            return recurse;
          }
          if (child instanceof UITabFocus) {
            return child;
          }
        }
      }
      return null;
    }

    // Limit the number of nanovg buffers we'll render in a single pass
    private static final int MAX_NVG_VIEWS_PER_PASS = 30;

    private final List<UIObject> glfwThreadChildren = new ArrayList<UIObject>();
    private final Queue<UI2dContext> renderQueue = new ArrayDeque<UI2dContext>();

    public void draw() {
      // The children array is a CopyOnWriteArrayList. Grab a proper copy
      // of it here and do drawing operations against that, so that we don't
      // have modifications to it in the middle of this draw() operation.
      this.glfwThreadChildren.clear();
      this.glfwThreadChildren.addAll(this.children);

      // Make sure view IDs for different window root objects to not conflict/collide
      short viewId = this.window.baseViewId;

      // Clear the whole window background to avoid edge-flicker
      this.viewClear.bind(this.window, viewId++).touch();

      // If the redraw flag is set, we need to walk all 2d hierarchies and
      // see which contexts need to be redrawn with the vg layer
      if (this.redrawFlag.compareAndSet(true, false)) {
        // Pre-pass over all 2d objects, set redraw flags on the UI2dComponent
        // objects and append to the list of 2d contexts that need rendering
        for (UIObject child : this.glfwThreadChildren) {
          if (child instanceof UI2dComponent child2d) {
            child2d.predraw(this.renderQueue, false);
          }
        }

        // Now we have all of our UI2dContexts ready to go, render all of them
        // as necessary. Note that this is not blitting to the main screen
        // framebuffer, it's rendering the UI2dContexts using NanoVG onto a
        // texture framebuffer owned by the UI2dContext
        UI2dContext context;
        while ((context = this.renderQueue.poll()) != null) {
          context.render(vg, this.window, viewId++);
          if ((viewId - this.window.baseViewId) > MAX_NVG_VIEWS_PER_PASS) {
            // We're going to have to get to the rest on the next pass..
            break;
          }
        }
      }

      // Finally, draw everything in the root view. Note that we don't
      // iterate over mutableChildren here because it could have changed. Instead
      // we use the drawList that we compiled above when we were preparing the
      // UI2dContext objects for rendering. We render from back to front,
      // re-binding views as needed
      boolean bind2d = true;
      for (UIObject child : this.glfwThreadChildren) {
        if (child instanceof UI2dContext child2d) {
          if (bind2d) {
            this.view2d.bind(this.window, viewId++);
            bind2d = false;
          }
          child2d.draw(this.ui, this.view2d);
        } else if (child instanceof UI3dContext context3d) {
          context3d.view.setId(this.window, viewId++);
          context3d.draw(this.ui, context3d.view);
          bind2d = true;
        }
      }
    }
  }

  public class Profiler {
    public long drawNanos = 0;
  }

  public final Profiler profiler = new Profiler();

  public final GLX lx;
  public final VGraphics vg;

  protected final UIRoot root;
  protected final UIRoot rootAlt;

  public final StringParameter statusMessageText =
    new StringParameter("Status Message")
    .setDescription("Parameter for status messages in the bottom bar");

  private static final long INIT_RUN = -1;
  private long lastMillis = INIT_RUN;

  private UIEventHandler topLevelKeyEventHandler = null;

  private class UIContextOverlay extends UI2dScrollContext {

    private boolean hideOnMousePress = false;

    private boolean mousePressed = false;

    private UI2dComponent overlayContent = null;

    private UIContextMenu contextMenu = null;

    public UIContextOverlay() {
      super(UI.this, 0, 0, 0, 0);
      setUI(UI.this);
      setBackgroundColor(0);
    }

    private void resizeContent(UI2dComponent overlayContent) {
      if (this.overlayContent == overlayContent) {
        _setOverlaySize();
      }
    }

    private void clearContent(UI2dComponent overlayContent) {
      if (this.overlayContent == overlayContent) {
        setContent(null, null);
      }
    }

    private void setContent(Window window, UI2dComponent overlayContent) {
      if (overlayContent == this.overlayContent) {
        // Don't re-show the same thing
        return;
      }
      if (this.overlayContent != null) {
        this.overlayContent.setVisible(false);
        this.overlayContent.removeFromContainer();

        // Remove the OverlayContainer from whichever root it was in
        if (this.parent != null) {
          this.parent.mutableChildren.remove(this);
          this.parent = null;
        }
      }
      this.overlayContent = overlayContent;
      this.contextMenu = null;
      if (overlayContent != null) {
        // If new content has been just set this frame as a result of some action,
        // then do not hide the overlay!
        this.hideOnMousePress = false;
        _setOverlaySize();

        float x = 0;
        float y = 0;
        UIObject component = overlayContent;
        while (component != root && component != null) {
          x += component.getX();
          y += component.getY();
          if (component instanceof UI2dScrollInterface) {
            UI2dScrollInterface scrollInterface = (UI2dScrollInterface) component;
            x += scrollInterface.getScrollX();
            y += scrollInterface.getScrollY();
          }
          component = component.getParent();
        }
        setPosition(x, y);
        overlayContent.setVisible(true);
        overlayContent.setPosition(0, 0);
        overlayContent.addToContainer(this);

        // Add to appropriate window root
        this.parent = getRoot(window);
        this.parent.mutableChildren.add(this);
      }
    }

    private void _setOverlaySize() {
      float contentWidth = overlayContent.getWidth();
      float contentHeight = overlayContent.getHeight();
      if (overlayContent instanceof UIContextMenu) {
        this.contextMenu = (UIContextMenu) overlayContent;
        float scrollHeight = contextMenu.getScrollHeight();
        setSize(contentWidth, scrollHeight);
        setScrollSize(contentWidth, contentHeight);
      } else {
        setScrollSize(contentWidth, contentHeight);
        setSize(contentWidth, contentHeight);
      }
    }

    @Override
    protected void drawBackground(UI ui, VGraphics vg) {
      UIContextMenu contextMenu = this.contextMenu;
      if (contextMenu != null) {
        float padding = contextMenu.getPadding();
        if (padding > 0) {
          vg.beginPath();
          vg.fillColor(ui.theme.deviceFocusedBackgroundColor);
          vgRoundedRect(contextMenu, vg, 0, 0, this.width, this.height);
          vg.fill();
        }
        vg.beginPath();
        vg.fillColor(contextMenu.getBackgroundColor());
        if (padding > 0) {
          vg.roundedRect(padding, padding, this.width - 2 * padding, this.height - 2*padding, 2);
        } else {
          vgRoundedRect(contextMenu, vg, 0, 0, this.width, this.height);
        }
        vg.fill();
      } else {
        super.drawBackground(ui, vg);
      }
    }

    @Override
    public void drawBorder(UI ui, VGraphics vg) {
      UIContextMenu contextMenu = this.contextMenu;
      if (contextMenu != null) {
        float padding = contextMenu.getPadding();
        UI2dComponent component = contextMenu;
        if (padding > 0) {
          // Cap the top and bottom of the scroll zone
          vg.beginPath();
          vg.fillColor(ui.theme.deviceFocusedBackgroundColor);
          vg.rect(padding, 0, this.width - 2*padding, padding);
          vg.rect(padding, this.height-padding, this.width - 2*padding, padding);
          vg.fill();
        }
        if (contextMenu.hasBorder()) {
          final float borderWeight = contextMenu.getBorderWeight();
          final float halfBorderWeight = borderWeight * 0.5f;
          vg.beginPath();
          vg.strokeWidth(borderWeight);
          vg.strokeColor(contextMenu.getBorderColor());
          vgRoundedRect(component, vg, halfBorderWeight, halfBorderWeight, this.width-borderWeight, this.height-borderWeight);
          vg.stroke();
          vg.strokeWidth(1);
        }
      }
    }

    @Override
    public void mousePressed(MouseEvent mouseEvent, float mx, float my) {
      super.mousePressed(mouseEvent, mx, my);
      this.mousePressed = true;
    }
  }

  /**
   * Contextual window overlay object
   */
  private UIContextOverlay contextOverlay;

  /**
   * Drop menu overlay object. This is distinct from the contextOverlay because it's allowed
   * to put a drop menu within a contextOverlay, but that's the only nesting allowed (no overlays
   * within overlays within overlays)
   */
  private UIContextOverlay dropMenuOverlay;

  /**
   * UI look and feel
   */
  public final UITheme theme;

  boolean midiMapping = false;
  boolean modulationSourceMapping = false;
  boolean modulationTargetMapping = false;
  boolean triggerSourceMapping = false;
  boolean triggerTargetMapping = false;
  LXParameterModulation highlightParameterModulation = null;
  private LXParameter highlightModulationTarget = null;
  public final MutableParameter highlightModulationTargetChanged = new MutableParameter();

  private UIControlTarget controlTarget = null;
  private UITriggerSource triggerSource = null;
  private UIModulationSource modulationSource = null;

  public UI(final GLX lx) throws IOException {
    if (UI.instance != null) {
      throw new IllegalStateException("May not create multiple instances of UI");
    }

    UI.instance = this;

    this.lx = lx;
    this.vg = lx.vg;

    this.root = new UIRoot(lx.windowEngine.mainWindow);
    this.rootAlt = new UIRoot(lx.windowEngine.altWindow);
    this.contextOverlay = new UIContextOverlay();
    this.dropMenuOverlay = new UIContextOverlay();
    LX.initProfiler.log("GLX: UI: Root");

    this.theme = new UITheme(this.vg);
    LX.initProfiler.log("GLX: UI: Theme");

    lx.addProjectListener(new LX.ProjectListener() {
      @Override
      public void projectChanged(File file, Change change) {
        switch (change) {
        case TRY -> statusMessageText.setValue("Loading project file: " + file.getName());
        case NEW -> statusMessageText.setValue("Created new project");
        case SAVE -> statusMessageText.setValue("Saved project file: " + file.getName());
        case OPEN -> statusMessageText.setValue("Opened project file: " + file.getName());
        }
      }
    });

    lx.engine.mapping.mode.addListener((p) -> {

      final LXMappingEngine.Mode mappingMode = lx.engine.mapping.getMode();

      final boolean mappingOff = mappingMode == LXMappingEngine.Mode.OFF;
      this.midiMapping = mappingMode == LXMappingEngine.Mode.MIDI;
      this.modulationSourceMapping = mappingMode == LXMappingEngine.Mode.MODULATION_SOURCE;
      this.modulationTargetMapping = mappingMode == LXMappingEngine.Mode.MODULATION_TARGET;
      this.triggerSourceMapping = mappingMode == LXMappingEngine.Mode.TRIGGER_SOURCE;
      this.triggerTargetMapping = mappingMode == LXMappingEngine.Mode.TRIGGER_TARGET;

      // Clear mapping state when mapping is finished
      if (mappingOff) {
        this.controlTarget = null;
        this.modulationSource = null;
        this.triggerSource = null;
      }
      if (this.triggerSourceMapping) {
        this.triggerSource = null;
      }
      if (this.modulationSourceMapping) {
        this.modulationSource = null;
      }

      if (this.midiMapping) {
        this.statusMessageText.setValue("Click on a control target to MIDI map, eligible controls are highlighted");
      } else if (this.modulationSourceMapping) {
        this.statusMessageText.setValue("Click on a modulation source, eligible sources are highlighted ");
      } else if (this.modulationTargetMapping) {
        LXNormalizedParameter sourceParameter = modulationSource.getModulationSource();
        if (sourceParameter == null) {
          this.statusMessageText.setValue("You are somehow mapping a non-existent source parameter, choose a destination");
        } else {
          this.statusMessageText.setValue("Select a modulation destination for " + sourceParameter.getCanonicalLabel() + ", eligible targets are highlighted");
        }
      } else if (this.triggerSourceMapping) {
        this.statusMessageText.setValue("Click on a trigger source, eligible sources are highlighted ");
      } else if (this.triggerTargetMapping) {
        this.statusMessageText.setValue("Select a trigger destination for " + triggerSource.getTriggerSource().getCanonicalLabel() + ", eligible targets are highlighted");
      } else {
        this.statusMessageText.setValue("");
      }

      this.root.redraw();
      this.rootAlt.redraw();
    });

    lx.engine.midi.addMappingListener(new LXMidiEngine.MappingListener() {

      @Override
      public void mappingRemoved(LXMidiEngine engine, LXMidiMapping mapping) {
      }

      @Override
      public void mappingAdded(LXMidiEngine engine, LXMidiMapping mapping) {
        if (midiMapping) {
          statusMessageText.setValue("Successfully mapped MIDI Ch." + (mapping.channel+1) + " " + mapping.getDescription() + " to " + mapping.parameter.getCanonicalLabel());
        }
      }
    });

    lx.statusMessage.addListener(p -> {
      if (!isMapping()) {
        statusMessageText.setValue(lx.statusMessage.getString());
      }
    });

    lx.errorChanged.addListener(p -> { showError(); }, true);

    lx.failure.addListener((p) -> {
      float width = getWidth() * .8f;
      float height = getHeight() * .8f;
      showContextOverlay(Window.MAIN,
        new UILabel(getWidth() * .1f, getHeight() * .1f, width, height)
        .setLabel(lx.failure.getString())
        .setBreakLines(true)
        .setPadding(8)
        .setTextAlignment(VGraphics.Align.LEFT, VGraphics.Align.TOP)
        .setBackgroundColor(this.theme.listBackgroundColor)
        .setBorderColor(this.theme.attentionColor)
        .setBorderWeight(2)
        .setBorderRounding(4)
        .setFontColor(this.theme.attentionColor)
      );
    });

    lx.preferences.uiTheme.addListener(p -> {
      UITheme.Theme theme = null;
      try {
        theme = UITheme.Theme.valueOf(this.lx.preferences.uiTheme.getString());
      } catch (Exception ignored) {}
      if (theme != null) {
        this.theme.setTheme(theme);
        redraw();
        redrawAlt();
      }
    }, true);
  }

  public void showError() {
    final LX.Error error = lx.getError();
    if (error != null) {
      if (error.cause != null) {
        showContextOverlay(Window.MAIN, new UIDialogBox(
          this,
          error.message,
          new String[] { "Copy Stack Trace", "Okay" },
          new int[] { UIDialogBox.OPTION_WIDTH * 2, UIDialogBox.OPTION_WIDTH },
          new Runnable[] {
            () -> { lx.setSystemClipboardString(error.getStackTrace()); },
            () -> { lx.popError(); }
          }).setError());
      } else {
        showContextOverlay(new UIDialogBox(this, error.message, () -> { lx.popError(); }).setError());
      }
    }
  }

  public LXParameter getHighlightModulationTarget() {
    return this.highlightModulationTarget;
  }

  public UI setHighlightModulationTarget(LXParameter highlightModulationTarget) {
    this.highlightModulationTarget = highlightModulationTarget;
    this.highlightModulationTargetChanged.bang();
    return this;
  }

  public UI setHighlightParameterModulation(LXParameterModulation highlightParameterModulation) {
    if (this.highlightParameterModulation != highlightParameterModulation) {
      this.highlightParameterModulation = highlightParameterModulation;
      this.root.redraw();
    }
    return this;
  }

  public void redraw() {
    this.root.redraw();
  }

  public void redrawAlt() {
    this.rootAlt.redraw();
  }

  public static UI get() {
    return UI.instance;
  }

  public void focusPrev(KeyEvent event) {
    UIObject focusTarget = getRoot(event.window).findPrevFocusable();
    if (focusTarget != null) {
      focusTarget.focus(event);
    }
  }

  public void focusNext(KeyEvent event) {
    UIObject focusTarget = getRoot(event.window).findNextFocusable();
    if (focusTarget != null) {
      focusTarget.focus(event);
    }
  }

  private boolean isMapping() {
    return this.midiMapping || this.modulationSourceMapping || this.modulationTargetMapping || this.triggerSourceMapping || this.triggerTargetMapping;
  }

  public void setMouseoverHelpText(UIObject object, String helpText) {
    setMouseoverHelpText(helpText, getRoot(object));
  }

  public void setMouseoverHelpText(String helpText) {
    setMouseoverHelpText(helpText, this.root);
  }

  public void setMouseoverHelpText(String helpText, UIRoot root) {
    if (!isMapping()) {
      root.contextualHelpText.setValue(helpText);
    }
  }

  void clearMouseoverHelpText() {
    if (!isMapping()) {
      this.root.contextualHelpText.setValue("");
      this.rootAlt.contextualHelpText.setValue("");
    }
  }

  public MouseCursor getMouseCursor(Window window) {
    return getRoot(window)._getMouseCursor();
  }

  /**
   * Sets an object to handle top-level input events
   *
   * @param eventHandler Event handler
   * @return this
   */
  public UI setTopLevelKeyEventHandler(UIEventHandler eventHandler) {
    this.topLevelKeyEventHandler = eventHandler;
    return this;
  }

  UI setControlTarget(UIControlTarget controlTarget) {
    this.lx.engine.mapping.setControlTarget(controlTarget.getControlTarget());
    LXParameter midiParameter = controlTarget.getControlTarget();
    if (midiParameter == null) {
      this.statusMessageText.setValue("Press a MIDI key or controller to map a non-existent parameter?");
    } else {
      this.statusMessageText.setValue("Press a MIDI key or controller to map " + midiParameter.getCanonicalLabel());
    }
    if (this.controlTarget != controlTarget) {
      if (this.controlTarget != null) {
        ((UI2dComponent) this.controlTarget).redraw();
      }
      this.controlTarget = controlTarget;
      if (this.controlTarget != null) {
        ((UI2dComponent) this.controlTarget).redraw();
      }
    }
    return this;
  }

  UIControlTarget getControlTarget() {
    return this.controlTarget;
  }

  public UI mapModulationOff() {
    this.lx.engine.mapping.setMode(LXMappingEngine.Mode.OFF);
    return this;
  }

  public UI mapTriggerSource() {
    return mapTriggerSource(null, this.lx.engine.modulation);
  }

  public UI mapTriggerSource(UITriggerSource triggerSource) {
    return mapTriggerSource(triggerSource, false);
  }

  public UI mapTriggerSource(UITriggerSource triggerSource, boolean preserveEngine) {
    return mapTriggerSource(triggerSource, preserveEngine ? this.lx.engine.mapping.getModulationEngine() : this.lx.engine.modulation);
  }

  public UI mapTriggerSource(UITriggerSource triggerSource, LXModulationEngine modulationEngine) {
    this.triggerSource = triggerSource;
    this.lx.engine.mapping.setMode(triggerSource == null ? LXMappingEngine.Mode.TRIGGER_SOURCE : LXMappingEngine.Mode.TRIGGER_TARGET, modulationEngine);
    return this;
  }

  UITriggerSource getTriggerSource() {
    return this.triggerSource;
  }

  LXComponent getTriggerSourceComponent() {
    final BooleanParameter source = this.triggerSource.getTriggerSource();
    if (source != null) {
      return source.getParent();
    }
    return null;
  }

  public UI mapModulationSource() {
    return mapModulationSource(null, this.lx.engine.modulation);
  }

  public UI mapModulationSource(UIModulationSource modulationSource) {
    return mapModulationSource(modulationSource, false);
  }

  public UI mapModulationSource(UIModulationSource modulationSource, boolean preserveEngine) {
    return mapModulationSource(modulationSource, preserveEngine ? this.lx.engine.mapping.getModulationEngine() : this.lx.engine.modulation);
  }

  public UI mapModulationSource(UIModulationSource modulationSource, LXModulationEngine modulationEngine) {
    this.modulationSource = modulationSource;
    this.lx.engine.mapping.setMode(modulationSource == null ? LXMappingEngine.Mode.MODULATION_SOURCE : LXMappingEngine.Mode.MODULATION_TARGET, modulationEngine);
    return this;
  }

  UIModulationSource getModulationSource() {
    return this.modulationSource;
  }

  /**
   * Add a task to be performed on every loop of the UI engine.
   *
   * @param loopTask Task to perform on every UI loop
   * @return this
   */
  public UI addLoopTask(LXLoopTask loopTask) {
    this.root.addLoopTask(loopTask);
    return this;
  }

  /**
   * Remove a task from the UI engine
   *
   * @param loopTask Task to stop performing on every UI loop
   * @return this
   */
  public UI removeLoopTask(LXLoopTask loopTask) {
    this.root.removeLoopTask(loopTask);
    return this;
  }

  /**
   * Add a 2d context to this UI
   *
   * @param layer UI layer
   * @return this
   */
  public UI addLayer(UI2dContext layer) {
    layer.addToContainer(this.root);
    return this;
  }

  /**
   * Add a 2d context to the second window
   *
   * @param layer UI layer
   * @return this
   */
  public UI addLayerAlt(UI2dContext layer) {
    layer.addToContainer(this.rootAlt);
    return this;
  }

  /**
   * Remove a 2d context from this UI
   *
   * @param layer UI layer
   * @return this UI
   */
  public UI removeLayer(UI2dContext layer) {
    layer.removeFromContainer();
    return this;
  }

  /**
   * Add a 3d context to this UI
   *
   * @param layer 3d context
   * @return this UI
   */
  public UI addLayer(UI3dContext layer) {
    this.root.mutableChildren.add(layer);
    layer.parent = this.root;
    layer.setUI(this);
    return this;
  }

  /**
   * Remove a 3d context layer from the UI
   *
   * @param layer 3d layer
   * @return this UI
   */
  public UI removeLayer(UI3dContext layer) {
    if (layer.parent != this.root && layer.parent != this.rootAlt) {
      throw new IllegalStateException("Cannot remove 3d layer which is not present");
    }
    layer.parent.mutableChildren.remove(layer);
    layer.parent = null;
    return this;
  }

  /**
   * Brings a layer to the top of the UI stack
   *
   * @param layer UI layer
   * @return this UI
   */
  public UI bringToTop(UI2dContext layer) {
    this.root.mutableChildren.remove(layer);
    this.root.mutableChildren.add(layer);
    return this;
  }

  /**
   * Specification of a relative position from one element to another
   */
  public static class Position {

    /**
     * Whether positioning is relative to the center or exterior corners of the source element
     */
    public enum Source {
      CORNER,
      CENTER;
    }

    /**
     * Where the target element is placed relative to the source
     */
    public enum Target {
      TOP_LEFT,
      TOP_RIGHT,
      BOTTOM_LEFT,
      BOTTOM_RIGHT,
      INSIDE_CORNER,
      CENTER,
    }

    public static final Position TOP_LEFT = new Position(Source.CORNER, Target.TOP_LEFT);
    public static final Position TOP_RIGHT = new Position(Source.CORNER, Target.TOP_RIGHT);
    public static final Position BOTTOM_LEFT = new Position(Source.CORNER, Target.BOTTOM_LEFT);
    public static final Position BOTTOM_RIGHT = new Position(Source.CORNER, Target.BOTTOM_RIGHT);
    public static final Position INSIDE_CORNER = new Position(Source.CORNER, Target.INSIDE_CORNER);
    public static final Position CENTER = new Position(Source.CENTER, Target.CENTER);
    public static final Position ABSOLUTE_CENTER = new Position(Source.CORNER, Target.CENTER);

    private final Source source;
    private final Target target;
    private float offsetX = 0, offsetY = 0, marginX = 0, marginY = 0, px = 0, py = 0;

    public Position(Source source, Target target) {
      this.source = source;
      this.target = target;
    }

    /**
     * Fixed absolute offset to computed position
     *
     * @param x X-offset
     * @param y Y-offset
     * @return this
     */
    public Position offset(float x, float y) {
      final Position that = new Position(this.source, this.target);
      that.offsetX = x;
      that.offsetY = y;
      return that;
    }

    /**
     * Additional margin from the corners of the source element (may be negative)
     *
     * @param x Distance from corner
     * @param y Distance from corner
     * @return this
     */
    public Position margin(float x, float y) {
      final Position that = new Position(this.source, this.target);
      that.marginX = x;
      that.marginY = y;
      return that;
    }

    private void compute(UI ui, UIObject source, UI2dComponent target) {
      float x = 0;
      float y = 0;
      UIObject offset = source;
      while (offset != null) {
        x += offset.getX();
        y += offset.getY();
        if (offset instanceof UI2dScrollInterface scrollInterface) {
          x += scrollInterface.getScrollX();
          y += scrollInterface.getScrollY();
        }
        offset = offset.getParent();
      }
      x += this.offsetX;
      y += this.offsetY;

      float cx = 0, cy = 0, ox = 0, oy = 0, mx = 0, my = 0;
      switch (this.source) {
        case CENTER -> {
          cx = source.getWidth() * .5f;
          cy = source.getHeight() * .5f;
        }
        case CORNER -> {
          ox = source.getWidth();
          oy = source.getHeight();
          mx = this.marginX;
          my = this.marginY;
        }
      }
      Target targetMode = this.target;
      if (this.target == Target.INSIDE_CORNER) {
        if (x + cx < ui.getWidth() * .5f) {
          targetMode = (y + cy < ui.getHeight() * .5f) ? Target.BOTTOM_RIGHT : Target.TOP_RIGHT;
        } else {
          targetMode = (y + cy < ui.getHeight() * .5f) ? Target.BOTTOM_LEFT : Target.TOP_LEFT;
        }
      }
      switch (targetMode) {
        case TOP_LEFT -> {
          x += cx - target.getWidth() - mx;
          y += cy - target.getHeight() - my;
        }
        case TOP_RIGHT -> {
          x += cx + ox + mx;
          y += cy - target.getHeight() - my;
        }
        case BOTTOM_LEFT -> {
          x += cx - target.getWidth() - mx;
          y += cy + oy + my;
        }
        case BOTTOM_RIGHT -> {
          x += cx + ox + mx;
          y += cy + oy + my;
        }
        case CENTER -> {
          x += cx - target.getWidth() * .5f;
          y += cy - target.getHeight() * .5f;
        }
        case INSIDE_CORNER -> {
          throw new IllegalStateException("Impossible case for targetMode to be INSIDE_CORNER");
        }
      }
      this.px = x;
      this.py = y;
    }

    private boolean isValid(UI ui, UIObject target) {
      return
        LXUtils.inRange(this.px, 0, ui.getWidth() - target.getWidth()) &&
        LXUtils.inRange(this.py, 0, ui.getHeight() - target.getHeight());
    }

    private void apply(UI ui, UI2dComponent target, boolean clamp) {
      if (clamp) {
        target.setPosition(
          LXUtils.clampf(this.px, 0, ui.getWidth() - target.getWidth()),
          LXUtils.clampf(this.py, 0, ui.getHeight() - target.getHeight())
        );
      } else {
        target.setPosition(this.px, this.py);
      }
    }
  }

  /**
   * Position the target element relative to the target
   *
   * @param target Target element (to be positioned)
   * @param source Source element (relative base)
   * @param positions Position specifications
   * @return this
   */
  public UI setPositionRelative(UI2dComponent target, UIObject source, Position ... positions) {
    return setPositionRelative(target, source, true, positions);
  }

  /**
   * Position the target element relative to the target
   *
   * @param target Target element (to be positioned)
   * @param source Source element (relative base)
   * @param clamp Whether to perform validity checks and clamp target placement in the UI window
   * @param positions Position specifications
   * @return this
   */
  public UI setPositionRelative(UI2dComponent target, UIObject source, boolean clamp, Position ... positions) {
    Position applyPosition = null;
    for (Position position : positions) {
      applyPosition = position;
      position.compute(this, source, target);
      if (!clamp || position.isValid(this, target)) {
        break;
      }
    }
    if (applyPosition != null) {
      applyPosition.apply(this, target, clamp);
    }
    return this;
  }

  public UI hideContextOverlay() {
    showContextOverlay(Window.MAIN, null);
    return this;
  }

  public UI showContextDialogMessage(String message) {
    return showContextOverlay(Window.MAIN, new UIDialogBox(this, message));
  }

  @Deprecated
  public UI showContextOverlay(UI2dComponent contextOverlay) {
    return showContextOverlay(Window.MAIN, contextOverlay);
  }

  public UI showContextOverlay(Window window, UI2dComponent contextOverlay) {
    this.contextOverlay.setContent(window, contextOverlay);
    return this;
  }

  public UI showContextOverlay(UI2dComponent contextOverlay, UIObject source) {
    return showContextOverlay(getWindow(source), contextOverlay);
  }

  public UI showContextOverlay(UI2dComponent contextOverlay, UIObject source, Position ... positions) {
    return showContextOverlay(contextOverlay, true, source, positions);
  }

  public UI showContextOverlay(UI2dComponent contextOverlay, boolean clamp, UIObject source, Position ... positions) {
    setPositionRelative(contextOverlay, source, clamp, positions);
    return showContextOverlay(getWindow(source), contextOverlay);
  }

  public UI resizeContextOverlay(UI2dComponent contextOverlay) {
    this.contextOverlay.resizeContent(contextOverlay);
    return this;
  }

  public UI clearContextOverlay(UI2dComponent contextOverlay) {
    this.contextOverlay.clearContent(contextOverlay);
    this.dropMenuOverlay.clearContent(contextOverlay);
    return this;
  }

  public UI hideDropMenu() {
    showDropMenu((Window) null, null);
    return this;
  }

  @Deprecated
  public UI showDropMenu(UIContextMenu dropMenu) {
    return showDropMenu(Window.MAIN, dropMenu);
  }

  public UI showDropMenu(UIObject source, UIContextMenu dropMenu) {
    return showDropMenu(getWindow(source), dropMenu);
  }

  public UI showDropMenu(Window window, UIContextMenu dropMenu) {
    this.dropMenuOverlay.setContent(window, dropMenu);
    return this;
  }

  void redraw(UI2dComponent component) {
    // Use atomic booleans here to create a memory barrier for the GLFW
    // UI rendering thread to see that the 2d hierarchy needs to be checked
    // for items that need redraw
    component.redrawFlag.set(true);

    UIRoot root = getRoot(component);
    if (root != null) {
      root.redrawFlag.set(true);
    }
  }

  public float getContentScaleX() {
    return this.lx.windowEngine.mainWindow.getUIContentScaleX();
  }

  public float getContentScaleY() {
    return this.lx.windowEngine.mainWindow.getUIContentScaleY();
  }

  public float getWidth() {
    return this.lx.windowEngine.mainWindow.getUIWidth();
  }

  public float getHeight() {
    return this.lx.windowEngine.mainWindow.getUIHeight();
  }

  public void resize() {
    this.root.resize();
    onResize();
  }

  public void resizeAlt() {
    this.rootAlt.resize();
    onResize();
  }

  /**
   * Draws the UI
   */
  public final void draw() {

    beginDraw();

    long drawStart = System.nanoTime();

    long nowMillis = System.currentTimeMillis();
    if (this.lastMillis == INIT_RUN) {
      // Initial frame is arbitrarily 16 milliseconds (~60 fps)
      this.lastMillis = nowMillis - 16;
    }
    double deltaMs = nowMillis - this.lastMillis;
    this.lastMillis = nowMillis;

    final boolean hasAltWindow = lx.windowEngine.altWindow.getFrameBuffer() != BGFX_INVALID_HANDLE;

    // Run loop tasks through the UI tree
    this.root.loop(deltaMs);
    if (hasAltWindow) {
      this.rootAlt.loop(deltaMs);
    }

    // Draw UIRoot object
    this.root.draw();
    if (hasAltWindow) {
      this.rootAlt.draw();
    }

    endDraw();

    this.profiler.drawNanos = System.nanoTime() - drawStart;
  }

  protected void beginDraw() {
    // Subclasses may override...
  }

  protected void endDraw() {
    // Subclasses may override...
  }

  protected void onResize() {
    // Subclasses may override
  }

  private UIRoot getRoot(long window) {
    return getRoot(window, true);
  }

  private UIRoot getRoot(long window, boolean fail) {
    if (window == lx.windowEngine.mainWindow.getHandle()) {
      return this.root;
    } else if (window == lx.windowEngine.altWindow.getHandle()) {
      return this.rootAlt;
    }
    if (fail) {
      throw new IllegalArgumentException("Unknown window handle: " + window);
    }
    return null;
  }

  public UIRoot getRoot(Window window) {
    return switch (window) {
    case MAIN -> this.root;
    case ALT -> this.rootAlt;
    };
  }

  private UIRoot getRoot(UIObject component) {
    UIObject candidate = component;
    while (candidate != null) {
      if (candidate instanceof UIRoot root) {
        return root;
      }
      candidate = candidate.getParent();
    }
    return null;
  }

  private Window getWindow(UIObject component) {
    final UIRoot root = getRoot(component);
    if (root == this.root) {
      return Window.MAIN;
    } else if (root == this.rootAlt) {
      return Window.ALT;
    }
    GLX.error("Component belongs to no UI window, defaulting to Window.MAIN: " + component);
    return Window.MAIN;
  }

  public void mouseEvent(MouseEvent mouseEvent) {
    final UIRoot root = getRoot(mouseEvent.window, false);
    if (root == null) {
      GLX.error("Ignoring mouseEvent for unknown window: " + mouseEvent.window);
      return;
    }
    switch (mouseEvent.getAction()) {
      case SCROLL -> root.mouseScroll(mouseEvent, mouseEvent.x, mouseEvent.y, mouseEvent.dx, mouseEvent.dy);
      case PRESS -> root.mousePressed(mouseEvent, mouseEvent.x, mouseEvent.y);
      case RELEASE -> root.mouseReleased(mouseEvent, mouseEvent.x, mouseEvent.y);
      case DRAG -> root.mouseDragged(mouseEvent, mouseEvent.x, mouseEvent.y, mouseEvent.dx, mouseEvent.dy);
      case MOVE -> root.mouseMoved(mouseEvent, mouseEvent.x, mouseEvent.y);
    }
  }

  public void keyEvent(KeyEvent keyEvent) {
    final UIRoot root = getRoot(keyEvent.window, false);
    if (root == null) {
      GLX.error("Ignoring keyEvent for unknown window: " + keyEvent.window);
      return;
    }

    _engineThreadDefaultKeyEvent(keyEvent);

    final char keyChar = keyEvent.getKeyChar();
    final int keyCode = keyEvent.getKeyCode();
    switch (keyEvent.getAction()) {
      case RELEASE ->  root.keyReleased(keyEvent, keyChar, keyCode);
      case PRESS, REPEAT ->  root.keyPressed(keyEvent, keyChar, keyCode);
      default -> throw new RuntimeException("Invalid keyEvent type: " + keyEvent.getAction());
    }
  }

  private void _engineThreadDefaultKeyEvent(KeyEvent keyEvent) {
    int keyCode = keyEvent.getKeyCode();
    KeyEvent.Action action = keyEvent.getAction();
    if (action == KeyEvent.Action.PRESS) {
      switch (keyCode) {
        case KeyEvent.VK_S -> {
          if (keyEvent.isCommand()) {
            if (keyEvent.isShiftDown() || lx.getProject() == null) {
              lx.showSaveProjectDialog();
            } else {
              lx.saveProject();
            }
          }
        }
        case KeyEvent.VK_O -> {
          if (keyEvent.isCommand()) {
            lx.showOpenProjectDialog();
          }
        }
      }
    }
  }

  public void gamepadEvent(GamepadEvent gamepadEvent) {
    switch (gamepadEvent.getAction()) {
      case BUTTON_PRESS -> this.root.onGamepadButtonPressed(gamepadEvent, gamepadEvent.button);
      case BUTTON_RELEASE -> this.root.onGamepadButtonReleased(gamepadEvent, gamepadEvent.button);
      case AXIS_CHANGE -> this.root.onGamepadAxisChanged(gamepadEvent, gamepadEvent.axis, gamepadEvent.axisValue);
    }
  }

  public void dispose() {
    hideContextOverlay();
    hideDropMenu();
    this.contextOverlay.dispose();
    this.dropMenuOverlay.dispose();
    this.root.dispose();
    this.rootAlt.dispose();
    this.theme.dispose();
  }
}
