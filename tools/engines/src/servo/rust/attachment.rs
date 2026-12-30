    let attachment = {
        let actual = response.actual_response();
        let disposition = actual.headers.get(header::CONTENT_DISPOSITION).and_then(|v| v.to_str().ok()).unwrap_or("");
        let mime = actual.headers.get(header::CONTENT_TYPE).and_then(|v| v.to_str().ok()).unwrap_or("");
        let file = disposition.split(';').next().unwrap_or("").trim().eq_ignore_ascii_case("attachment")
            || mime.split(';').next().unwrap_or("").trim().eq_ignore_ascii_case("application/octet-stream");
        (file && request.destination == Destination::Document && request.mode == RequestMode::Navigate
            && actual.status.is_success() && matches!(current_scheme, "http" | "https"))
            .then(|| (disposition.to_owned(), mime.to_owned(), request.url().to_string()))
    };
    if let Some((disposition, mime, url)) = attachment {
        if !response_loaded {
            wait_for_response(request, &mut response, &mut net_traits::DiscardFetch, done_chan, context).await;
        }
        let actual = response.actual_response();
        if !response.is_network_error() && response.termination_reason.is_none() {
            if let ResponseBody::Done(body) = &*actual.body.lock() {
                if let Some(save) = crate::VIUM_DOWNLOAD.get() {
                    save(&url, &disposition, &mime, body);
                }
            }
        }
        response.status = HttpStatus::from(StatusCode::NO_CONTENT);
        response.headers.clear();
        response.actual_response_mut().status = HttpStatus::from(StatusCode::NO_CONTENT);
        response.actual_response_mut().headers.clear();
        target.process_response(request, &response);
        target.process_response_eof(request, &response);
        context.state.http_cache.update_awaiting_consumers(request, &response).await;
        return response;
    }
