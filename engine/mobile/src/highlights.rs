//! Read text markup from PDF quadrilaterals in the same view coordinates as selection.
use super::*;

// PDF writers use both perimeter and Z order. The union of the four triangles
// is the convex hull regardless of the order in which the corners were stored.
fn covers(q: &[[f32; 2]; 4], p: [f32; 2]) -> bool {
    let cross = |a: [f32; 2], b: [f32; 2]| (b[0] - a[0]) * (p[1] - a[1]) - (b[1] - a[1]) * (p[0] - a[0]);
    [[0, 1, 2], [0, 1, 3], [0, 2, 3], [1, 2, 3]].iter().any(|&[a, b, c]| {
        let sides = [cross(q[a], q[b]), cross(q[b], q[c]), cross(q[c], q[a])];
        sides.iter().sum::<f32>().abs() > 0.001 && (sides.iter().all(|s| *s >= 0.) || sides.iter().all(|s| *s <= 0.))
    })
}

fn literal(value: &str, markdown: bool) -> String {
    let mut result = String::new();
    for word in value.split_whitespace() {
        if !result.is_empty() {
            result.push(' ');
        }
        for c in word.chars() {
            if markdown && "\\`*_{}[]<>!|~".contains(c) {
                result.push('\\');
            }
            result.push(c);
        }
    }
    result
}

#[uniffi::export]
impl MobileSession {
    pub fn export_highlights(&self, doc: u64, markdown: bool, notes: bool) -> Result<String, MobileError> {
        let marks = self.with_doc(doc, |d| {
            if !d.allows_copying() {
                return Err(MobileError::Command("Copying is restricted for this PDF".into()));
            }
            let mut marks = Vec::new();
            for a in &d.info.annotations {
                if !matches!(a.subtype.as_str(), "Highlight" | "Underline") {
                    continue;
                }
                let Some(page) = d.info.pages.get(a.page) else { continue };
                let quads: Vec<_> = a.quads.iter().map(|q| std::array::from_fn(|i| page.user_to_view(q[2 * i], q[2 * i + 1]))).collect();
                marks.push((a.page, quads, if notes { a.contents.clone() } else { None }));
            }
            Ok(marks)
        })??;
        let mut output = String::new();
        let mut previous = None;
        for (page, quads, note) in marks {
            let text = self.page_text(doc, page as u32)?;
            let mut runs = Vec::new();
            let mut start = None;
            for (i, g) in text.glyphs.iter().enumerate() {
                let [l, t, r, b] = g.rect;
                if quads.iter().any(|q| covers(q, [(l + r) * 0.5, (t + b) * 0.5])) {
                    start.get_or_insert(i);
                } else if let Some(s) = start.take() {
                    runs.push(text.text_of(s..i));
                }
            }
            if let Some(s) = start {
                runs.push(text.text_of(s..text.glyphs.len()));
            }
            let passage = literal(&runs.join(" "), markdown);
            if passage.is_empty() {
                continue;
            }
            if previous != Some(page) {
                if !output.is_empty() {
                    output.push('\n');
                }
                if markdown {
                    output.push_str("## ");
                }
                output.push_str(&format!("Page {}\n", page + 1));
                previous = Some(page);
            }
            output.push_str(&format!("- {passage}\n"));
            if let Some(note) = note.filter(|s| !s.trim().is_empty()) {
                output.push_str(&format!("  - Note: {}\n", literal(&note, markdown)));
            }
        }
        Ok(output)
    }
}
