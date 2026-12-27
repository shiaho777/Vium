#include "components/messages/android/message_dispatcher_bridge.h"

#include "base/android/jni_android.h"
#include "base/check.h"
#include "content/public/browser/web_contents.h"
#include "ui/android/window_android.h"

#include "components/messages/android/jni_headers/MessageDispatcherBridge_jni.h"

namespace messages {

bool MessageDispatcherBridge::EnqueueMessage(MessageWrapper* message,
                                             content::WebContents* web_contents,
                                             MessageScopeType scope_type,
                                             MessagePriority priority) {
  CHECK(!message->is_in_queue());
  JNIEnv* env = base::android::AttachCurrentThread();
  if (Java_MessageDispatcherBridge_enqueueMessage(
          env, message->GetJavaMessageWrapper(),
          web_contents->GetJavaWebContents(), static_cast<int>(scope_type),
          priority == MessagePriority::kUrgent) == JNI_TRUE) {
    message->SetMessageEnqueued(
        web_contents->GetTopLevelNativeWindow()->GetJavaObject());
    return true;
  }
  return false;
}

bool MessageDispatcherBridge::EnqueueWindowScopedMessage(
    MessageWrapper* message,
    ui::WindowAndroid* window_android,
    MessagePriority priority) {
  return EnqueueWindowScopedMessage(message, window_android->GetJavaObject(),
                                    priority);
}

}
