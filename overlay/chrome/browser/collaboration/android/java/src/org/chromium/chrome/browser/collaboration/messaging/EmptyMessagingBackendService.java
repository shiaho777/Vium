package org.chromium.chrome.browser.collaboration.messaging;

import org.chromium.build.annotations.NullMarked;
import org.chromium.components.collaboration.messaging.ActivityLogItem;
import org.chromium.components.collaboration.messaging.ActivityLogQueryParams;
import org.chromium.components.collaboration.messaging.MessagingBackendService;
import org.chromium.components.collaboration.messaging.PersistentMessage;
import org.chromium.components.collaboration.messaging.PersistentNotificationType;
import org.chromium.components.tab_group_sync.EitherId.EitherGroupId;
import org.chromium.components.tab_group_sync.EitherId.EitherTabId;

import java.util.List;

@NullMarked
final class EmptyMessagingBackendService implements MessagingBackendService {
    static final EmptyMessagingBackendService INSTANCE = new EmptyMessagingBackendService();

    private EmptyMessagingBackendService() {}

    @Override
    public void setInstantMessageDelegate(InstantMessageDelegate delegate) {}

    @Override
    public void addPersistentMessageObserver(PersistentMessageObserver observer) {}

    @Override
    public void removePersistentMessageObserver(PersistentMessageObserver observer) {}

    @Override
    public boolean isInitialized() {
        return false;
    }

    @Override
    public List<PersistentMessage> getMessagesForTab(
            EitherTabId tabId, @PersistentNotificationType int type) {
        return List.of();
    }

    @Override
    public List<PersistentMessage> getMessagesForGroup(
            EitherGroupId groupId, @PersistentNotificationType int type) {
        return List.of();
    }

    @Override
    public List<PersistentMessage> getMessages(@PersistentNotificationType int type) {
        return List.of();
    }

    @Override
    public List<ActivityLogItem> getActivityLog(ActivityLogQueryParams params) {
        return List.of();
    }

    @Override
    public void clearDirtyTabMessagesForGroup(String collaborationId) {}

    @Override
    public void clearPersistentMessage(String messageId, @PersistentNotificationType int type) {}
}
