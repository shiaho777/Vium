pub(crate) mod vium_forms {
    use super::*;
    use serde_json::{Value, json};
    use std::cell::RefCell;
    use std::sync::atomic::{AtomicU64, Ordering};

    type Input = DomRoot<HTMLInputElement>;
    type Pending = (String, String, String, String, Vec<String>);
    static NEXT: AtomicU64 = AtomicU64::new(0);
    thread_local! {
        static EDITED: RefCell<Vec<String>> = const { RefCell::new(Vec::new()) };
        static PENDING: RefCell<Option<Pending>> = const { RefCell::new(None) };
    }

    fn eligible(doc: &Document, form: &HTMLFormElement) -> Option<(String, String)> {
        if !doc.window().is_top_level()
            || !doc.is_fully_active()
            || !form.Method().eq_ignore_ascii_case("post")
        {
            return None;
        }
        let target = form.Target().to_ascii_lowercase();
        if !target.is_empty() && target != "_self" {
            return None;
        }
        let url = url::Url::parse(doc.url().as_str()).ok()?;
        let action = url.join(&form.Action().to_string()).ok()?;
        if url.scheme() != "https"
            || url.origin() != action.origin()
            || !action.username().is_empty()
            || action.password().is_some()
            || !url.username().is_empty()
            || url.password().is_some()
        {
            return None;
        }
        Some((url.into(), action.into()))
    }

    fn inputs(cx: &mut JSContext, form: &HTMLFormElement) -> Vec<Input> {
        let all: Vec<_> = form
            .controls
            .borrow()
            .iter()
            .filter_map(|element| {
                let input = element.downcast::<HTMLInputElement>()?;
                if input.Disabled()
                    || input.ReadOnly()
                    || element.is_disabled_by_ancestor_fieldset(cx.no_gc())
                {
                    return None;
                }
                Some(DomRoot::from_ref(input))
            })
            .take(129)
            .collect();
        if all.len() > 128 {
            return Vec::new();
        }
        all.into_iter()
            .filter(|input| {
                input
                    .upcast::<Node>()
                    .border_box(cx)
                    .is_some_and(|b| !b.is_empty())
            })
            .collect()
    }

    fn hint(input: &HTMLInputElement) -> String {
        input
            .upcast::<Element>()
            .get_string_attribute(&local_name!("autocomplete"))
            .to_string()
            .trim()
            .to_ascii_lowercase()
    }

    fn key(input: &HTMLInputElement) -> String {
        let node = input.upcast::<Node>();
        node.unique_id(node.owner_doc().window().pipeline_id())
    }

    fn credentials(fields: &[Input]) -> Option<(Option<usize>, usize)> {
        let mut passwords = fields
            .iter()
            .enumerate()
            .filter(|(_, f)| f.Type() == "password");
        let (index, secret) = passwords.next()?;
        if passwords.any(|(_, field)| !hint(field).ends_with("new-password"))
            || hint(secret).ends_with("new-password")
            || hint(secret).ends_with("one-time-code")
            || (fields.iter().filter(|f| f.Type() == "password").count() > 1
                && !hint(secret).ends_with("current-password"))
        {
            return None;
        }
        let names = fields[..index]
            .iter()
            .enumerate()
            .filter(|(_, f)| matches!(f.Type().to_string().as_str(), "text" | "email" | "tel"));
        let mut username = None;
        for (n, input) in names {
            if hint(input).ends_with("one-time-code") {
                continue;
            }
            username = Some(n);
            if hint(input).ends_with("username") {
                break;
            }
        }
        Some((username, index))
    }

    fn profile(input: &HTMLInputElement) -> Option<(String, String)> {
        if !matches!(
            input.Type().to_string().as_str(),
            "text" | "email" | "tel" | "number" | "month" | "search"
        ) {
            return None;
        }
        let hint = hint(input);
        let mut tokens = hint.split_ascii_whitespace().collect::<Vec<_>>();
        let field = tokens.pop()?;
        if !matches!(
            field,
            "name"
                | "given-name"
                | "family-name"
                | "additional-name"
                | "organization"
                | "email"
                | "tel"
                | "street-address"
                | "address-line1"
                | "address-line2"
                | "address-level1"
                | "address-level2"
                | "postal-code"
                | "country"
                | "country-name"
                | "cc-name"
                | "cc-number"
                | "cc-exp"
                | "cc-exp-month"
                | "cc-exp-year"
        ) {
            return None;
        }
        Some((tokens.join(" "), field.to_owned()))
    }

    fn notify(login: bool, data: Value) {
        if let Some(send) = crate::VIUM_FORM.get() {
            send(login, data)
        }
    }

    pub(crate) fn submit(cx: &mut JSContext, form: &HTMLFormElement, destination: &str) {
        let doc = form.upcast::<Node>().owner_doc();
        let Some((url, action)) = eligible(&doc, form) else {
            return;
        };
        if destination != action || !doc.window().has_transient_activation() {
            return;
        }
        let fields = inputs(cx, form);
        if !fields.iter().any(|field| field.Type() == "password") {
            let mut names = fields.iter().filter(|field| {
                matches!(field.Type().to_string().as_str(), "text" | "email" | "tel")
                    && hint(field).split_ascii_whitespace().last() == Some("username")
            });
            if let Some(field) = names.next() {
                let name = field.Value().to_string();
                if names.next().is_none() && !name.is_empty() && name.len() <= 1024 {
                    notify(true, json!({"type":"username","url":url,"action":action,"username":name}));
                }
            }
        }
        if let Some((username, index)) = credentials(&fields) {
            if fields.iter().any(|field| hint(field).ends_with("new-password")) {
                return;
            }
            let secret = fields[index].Value().to_string();
            if !secret.is_empty() && secret.len() <= 4096 {
                let name = username
                    .map(|n| fields[n].Value().to_string())
                    .unwrap_or_default();
                notify(
                    true,
                    json!({"type":"submit","url":url,"action":action,"username":name,"password":secret}),
                );
            }
            return;
        }
        if fields.len() > 64
            || form
                .upcast::<Element>()
                .get_string_attribute(&local_name!("autocomplete"))
                .eq_ignore_ascii_case("off")
        {
            return;
        }
        let changed = EDITED.with_borrow(|keys| {
            fields
                .iter()
                .filter(|field| keys.contains(&key(field)))
                .filter_map(|field| profile(field))
                .map(|p| p.0)
                .collect::<std::collections::BTreeSet<_>>()
        });
        if changed.len() != 1 {
            return;
        }
        let mut values = serde_json::Map::new();
        for input in fields {
            let Some((section, name)) = profile(&input) else {
                continue;
            };
            if !changed.contains(&section) || name.starts_with("cc-") {
                continue;
            }
            let value = input.Value().to_string();
            let value = value.trim();
            if value.is_empty() || value.len() > 256 {
                continue;
            }
            if values.get(&name).is_some_and(|old: &Value| old != value) {
                return;
            }
            values.insert(name, json!(value));
        }
        if values.contains_key("street-address") || values.contains_key("address-line1") {
            notify(
                false,
                json!({"type":"address","id":"submit","url":url,"action":action,"values":values}),
            );
        }
    }

    pub(crate) fn event(cx: &mut JSContext, event: &Event, target: &EventTarget) {
        if !event.IsTrusted() {
            return;
        }
        let kind = event.type_().to_string();
        if kind != "focusin" && kind != "input" && kind != "focusout" {
            return;
        }
        let Some(node) = target.downcast::<Node>() else {
            return;
        };
        let doc = node.owner_doc();
        if !doc.window().is_top_level() || doc.url().scheme() != "https" {
            return;
        }
        if kind == "focusout" {
            if let Some((id, url, _, _, _)) = PENDING.take() {
                notify(false, json!({"type":"dismiss","id":id,"url":url}));
            }
            return;
        }
        if !doc.window().has_transient_activation() {
            return;
        }
        let Some(input) = target.downcast::<HTMLInputElement>() else {
            return;
        };
        if kind == "input" {
            if profile(input).is_some_and(|(_, kind)| !kind.starts_with("cc-")) {
                let id = key(input);
                EDITED.with_borrow_mut(|fields| {
                    if !fields.contains(&id) {
                        if fields.len() == 128 {
                            fields.remove(0);
                        }
                        fields.push(id);
                    }
                });
            }
            return;
        }
        let Some(form) = input.GetForm() else { return };
        let Some((url, action)) = eligible(&doc, &form) else {
            return;
        };
        let fields = inputs(cx, &form);
        let Some(index) = fields
            .iter()
            .position(|candidate| std::ptr::eq(&**candidate, input))
        else {
            return;
        };
        let id = NEXT.fetch_add(1, Ordering::Relaxed).to_string();
        let keys = fields
            .iter()
            .map(|f| format!("{}:{}:{}", key(f), f.Type(), hint(f)))
            .collect();
        PENDING.set(Some((
            id.clone(),
            url.clone(),
            action.clone(),
            key(input),
            keys,
        )));
        if let Some((_, password)) = credentials(&fields) {
            if password == index && input.Value().is_empty() {
                notify(
                    true,
                    json!({"type":"fill","url":url,"action":action,"requestId":id}),
                );
            }
            return;
        }
        let Some((section, field)) = profile(input) else {
            return;
        };
        let Some(rect) = node.border_box(cx) else {
            return;
        };
        let types = fields
            .iter()
            .filter_map(|f| profile(f))
            .filter(|(group, name)| {
                *group == section && field.starts_with("cc-") == name.starts_with("cc-")
            })
            .map(|(_, name)| name)
            .collect::<std::collections::BTreeSet<_>>();
        notify(
            false,
            json!({"type":"fill","url":url,"action":action,"id":id,"field":field,"fields":types,
            "rect":[rect.min_x().to_f64_px(),rect.min_y().to_f64_px(),rect.max_x().to_f64_px(),rect.max_y().to_f64_px()]}),
        );
    }

    pub(crate) fn apply(cx: &mut JSContext, doc: &Document, id: &str) {
        let Some(take) = crate::VIUM_TAKE.get() else {
            return;
        };
        let Some(data) = take(id) else { return };
        let Some((request, url, action, focus, keys)) = PENDING.take() else {
            return;
        };
        if request != id {
            return;
        }
        let Some(element) = doc.GetActiveElement() else {
            return;
        };
        let Some(input) = element.downcast::<HTMLInputElement>() else {
            return;
        };
        if key(input) != focus {
            return;
        }
        let Some(form) = input.GetForm() else { return };
        if eligible(doc, &form) != Some((url, action)) {
            return;
        }
        let fields = inputs(cx, &form);
        if !fields
            .iter()
            .map(|f| format!("{}:{}:{}", key(f), f.Type(), hint(f)))
            .eq(keys)
        {
            return;
        }
        let mut changes = Vec::new();
        if let Some((username, index)) = credentials(&fields) {
            if key(&fields[index]) != focus || !input.Value().is_empty() || data["requestId"] != id
            {
                return;
            }
            let Some(password) = data["password"].as_str() else {
                return;
            };
            if let (Some(n), Some(name)) = (username, data["username"].as_str()) {
                let existing = fields[n].Value().to_string();
                if !existing.is_empty() && existing != name {
                    return;
                }
                if existing.is_empty() {
                    changes.push((n, name));
                }
            }
            changes.push((index, password));
        } else if let Some((section, kind)) = profile(input) {
            if data["id"] != id {
                return;
            }
            for (n, field) in fields.iter().enumerate() {
                let Some((group, name)) = profile(field) else {
                    continue;
                };
                if section != group || kind.starts_with("cc-") != name.starts_with("cc-") {
                    continue;
                }
                if key(field) != focus && !field.Value().is_empty() {
                    continue;
                }
                if let Some(value) = data["values"][&name].as_str() {
                    changes.push((n, value))
                }
            }
        }
        for &(n, value) in &changes {
            if fields[n].SetValue(cx, DOMString::from(value)).is_err() {
                return;
            }
        }
        for (n, _) in changes {
            let target = fields[n].upcast::<EventTarget>();
            target.fire_bubbling_event(cx, Atom::from("input"));
            target.fire_bubbling_event(cx, Atom::from("change"));
        }
    }
}
