        if let Some(metadata) = metadata.as_ref() &&
            let Some(id) = element.player_id() &&
            let Some(response) = crate::VIUM_RESPONSE.get()
        {
            let url = &metadata.final_url;
            let mime = metadata.headers.as_ref().and_then(|h|h.get("content-type"))
                .and_then(|v|v.to_str().ok()).unwrap_or("").split(';').next().unwrap_or("").trim().to_ascii_lowercase();
            let path = url.path().to_ascii_lowercase();
            let adaptive = matches!(url.scheme(),"https" | "http") &&
                (matches!(mime.as_str(),"application/dash+xml" | "application/vnd.apple.mpegurl" | "application/x-mpegurl" | "audio/mpegurl") ||
                path.ends_with(".mpd") || path.ends_with(".m3u8"));
            let attr = |name: &str|element.upcast::<Element>().get_attribute_string_value(&LocalName::from(name)).unwrap_or_default();
            let opts = serde_json::json!({
                "adaptive": adaptive,
                "url": if adaptive {url.as_str()} else {""},
                "type": mime,
                "page": element.owner_window().get_url().as_str(),
                "size": self.expected_content_length,
                "system": attr("data-drm-system"),
                "license": attr("data-license-url")
            });
            if is_seekable && let Some(range) = metadata.headers.as_ref().and_then(|h|h.typed_get::<ContentRange>()) &&
                range.bytes_range().is_some_and(|(start,_)|start!=self.content_length_to_discard) {
                element.media_data_processing_fatal_steps(cx, MEDIA_ERR_NETWORK);
                return;
            }
            response(id,self.content_length_to_discard,self.expected_content_length,&opts.to_string());
            if let Some(ref mut fetch) = *element.current_fetch_context.borrow_mut() {
                if adaptive {
                    fetch.set_origin_clean(false);
                    fetch.cancel(CancelReason::Abort);
                    element.network_state.set(NetworkState::Idle);
                    return;
                }
                fetch.data_source().borrow_mut().set_locked(false);
            }
        }
