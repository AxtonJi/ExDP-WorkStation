package pku.axtonji.exdp.workstation.input;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.hardware.input.IInputManager;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.KeyEventHidden;
import android.view.LayoutInflater;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Toast;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import com.google.android.material.textfield.TextInputEditText;
import dev.rikka.tools.refine.Refine;
import pku.axtonji.exdp.workstation.R;
import pku.axtonji.exdp.workstation.State;
import pku.axtonji.exdp.workstation.TouchpadAccessibilityService;
import pku.axtonji.exdp.workstation.TouchpadActivity;
import java.util.concurrent.ExecutorService;

/**
 * Material 3 Modal Bottom Sheet allowing users to type with their phone's native soft keyboard
 * (e.g. Gboard / Chinese IME) and relay text or desktop shortcut keys directly to the focused
 * window on the external display. Supports both privileged input injection (Root / Shizuku ADB)
 * and pure Accessibility fallback.
 */
public final class KeyboardRelayDialog {

  public static void show(
      Context context,
      IInputManager inputManager,
      int displayId,
      ExecutorService executor,
      Runnable onDismissCallback) {
    BottomSheetDialog dialog = new BottomSheetDialog(context);
    View root = LayoutInflater.from(context).inflate(R.layout.sheet_keyboard_relay, null, false);
    dialog.setContentView(root);
    if (dialog.getWindow() != null) {
      dialog
          .getWindow()
          .setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
    }

    TextInputEditText input = root.findViewById(R.id.keyboard_relay_input);
    MaterialButton sendBtn = root.findViewById(R.id.keyboard_relay_send_btn);

    Runnable sendAction =
        () -> {
          String text = input.getText() != null ? input.getText().toString() : "";
          if (text.isEmpty()) return;
          if (inputManager != null) {
            input.setText("");
            executor.execute(() -> _sendText(context, inputManager, displayId, text));
            return;
          }
          TouchpadAccessibilityService a11y = TouchpadAccessibilityService.getInstance();
          if (a11y != null && a11y.inputTextOnDisplay(context, displayId, text)) {
            input.setText("");
            return;
          }
          // Fallback when no focused editable field is exposed to Accessibility: copy to clipboard.
          ClipboardManager cm =
              (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
          if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("ExDP WorkStation", text));
            input.setText("");
            Toast.makeText(context, R.string.keyboard_relay_copied_fallback, Toast.LENGTH_SHORT)
                .show();
          } else {
            Toast.makeText(context, R.string.shizuku_required, Toast.LENGTH_SHORT).show();
          }
        };

    sendBtn.setOnClickListener(v -> sendAction.run());
    input.setOnEditorActionListener(
        (v, actionId, event) -> {
          if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE) {
            sendAction.run();
            return true;
          }
          return false;
        });

    _bindKeyChip(root, R.id.key_enter, inputManager, displayId, executor, KeyEvent.KEYCODE_ENTER, 0);
    _bindKeyChip(root, R.id.key_backspace, inputManager, displayId, executor, KeyEvent.KEYCODE_DEL, 0);
    _bindKeyChip(root, R.id.key_tab, inputManager, displayId, executor, KeyEvent.KEYCODE_TAB, 0);
    _bindKeyChip(root, R.id.key_esc, inputManager, displayId, executor, KeyEvent.KEYCODE_ESCAPE, 0);
    _bindKeyChip(root, R.id.key_left, inputManager, displayId, executor, KeyEvent.KEYCODE_DPAD_LEFT, 0);
    _bindKeyChip(root, R.id.key_up, inputManager, displayId, executor, KeyEvent.KEYCODE_DPAD_UP, 0);
    _bindKeyChip(root, R.id.key_down, inputManager, displayId, executor, KeyEvent.KEYCODE_DPAD_DOWN, 0);
    _bindKeyChip(root, R.id.key_right, inputManager, displayId, executor, KeyEvent.KEYCODE_DPAD_RIGHT, 0);
    _bindKeyChip(
        root,
        R.id.key_select_all,
        inputManager,
        displayId,
        executor,
        KeyEvent.KEYCODE_A,
        KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON);
    _bindKeyChip(
        root,
        R.id.key_copy,
        inputManager,
        displayId,
        executor,
        KeyEvent.KEYCODE_C,
        KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON);
    _bindKeyChip(
        root,
        R.id.key_paste,
        inputManager,
        displayId,
        executor,
        KeyEvent.KEYCODE_V,
        KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON);

    input.requestFocus();
    dialog.setOnDismissListener(
        d -> {
          if (onDismissCallback != null) onDismissCallback.run();
        });
    dialog.show();
  }

  private static void _bindKeyChip(
      View root,
      int chipId,
      IInputManager inputManager,
      int displayId,
      ExecutorService executor,
      int keyCode,
      int metaState) {
    Chip chip = root.findViewById(chipId);
    if (chip == null) return;
    chip.setOnClickListener(
        v -> {
          if (inputManager != null) {
            executor.execute(() -> _injectKeyPair(inputManager, displayId, keyCode, metaState));
            return;
          }
          TouchpadAccessibilityService a11y = TouchpadAccessibilityService.getInstance();
          if (a11y != null && a11y.performKeyActionOnDisplay(v.getContext(), displayId, keyCode, metaState)) {
            return;
          }
          Toast.makeText(v.getContext(), R.string.keyboard_relay_key_needs_shizuku, Toast.LENGTH_SHORT)
              .show();
        });
  }

  private static void _sendText(
      Context context, IInputManager inputManager, int displayId, String text) {
    try {
      TouchpadActivity.setFocus(inputManager, displayId);
      KeyCharacterMap kcm = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD);
      KeyEvent[] events = kcm.getEvents(text.toCharArray());
      if (events != null && events.length > 0) {
        for (KeyEvent ev : events) {
          long now = SystemClock.uptimeMillis();
          KeyEvent timed =
              new KeyEvent(
                  now,
                  now,
                  ev.getAction(),
                  ev.getKeyCode(),
                  ev.getRepeatCount(),
                  ev.getMetaState(),
                  KeyCharacterMap.VIRTUAL_KEYBOARD,
                  0,
                  0,
                  InputDevice.SOURCE_KEYBOARD);
          KeyEventHidden hidden = Refine.unsafeCast(timed);
          hidden.setDisplayId(displayId);
          inputManager.injectInputEvent(timed, TouchpadActivity.INJECT_INPUT_EVENT_MODE_ASYNC);
        }
        return;
      }
      // Non-ASCII (e.g. Chinese / emoji): place into system clipboard and trigger Ctrl+V on target display.
      ClipboardManager cm =
          (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
      if (cm != null) {
        cm.setPrimaryClip(ClipData.newPlainText("ExDP WorkStation", text));
        Thread.sleep(60);
        _injectKeyPair(
            inputManager,
            displayId,
            KeyEvent.KEYCODE_V,
            KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON);
      }
    } catch (Throwable e) {
      State.log("keyboard relay send failed: " + e.getMessage());
    }
  }

  private static void _injectKeyPair(
      IInputManager inputManager, int displayId, int keyCode, int metaState) {
    try {
      TouchpadActivity.setFocus(inputManager, displayId);
      long now = SystemClock.uptimeMillis();
      KeyEvent down =
          new KeyEvent(
              now,
              now,
              KeyEvent.ACTION_DOWN,
              keyCode,
              0,
              metaState,
              KeyCharacterMap.VIRTUAL_KEYBOARD,
              0,
              0,
              InputDevice.SOURCE_KEYBOARD);
      KeyEventHidden downHidden = Refine.unsafeCast(down);
      downHidden.setDisplayId(displayId);
      inputManager.injectInputEvent(down, TouchpadActivity.INJECT_INPUT_EVENT_MODE_ASYNC);

      KeyEvent up =
          new KeyEvent(
              now,
              now + 10,
              KeyEvent.ACTION_UP,
              keyCode,
              0,
              metaState,
              KeyCharacterMap.VIRTUAL_KEYBOARD,
              0,
              0,
              InputDevice.SOURCE_KEYBOARD);
      KeyEventHidden upHidden = Refine.unsafeCast(up);
      upHidden.setDisplayId(displayId);
      inputManager.injectInputEvent(up, TouchpadActivity.INJECT_INPUT_EVENT_MODE_ASYNC);
    } catch (Throwable e) {
      State.log("injectKeyPair failed: " + e.getMessage());
    }
  }
}
