"""PII masking applied in code before any text reaches a model or a log line at level `full`."""

from __future__ import annotations

import re

_EMAIL = re.compile(r"[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}")
_IBAN = re.compile(r"\b[A-Z]{2}\d{2}(?: ?[A-Z0-9]{4}){2,7}(?: ?[A-Z0-9]{1,3})?\b")
_CARD = re.compile(r"\b(?:\d[ -]?){13,19}\b")
_PHONE = re.compile(r"(?<![\w.])\+?\d[\d ()-]{7,}\d(?![\w.])")


def luhn_ok(digits: str) -> bool:
    total = 0
    for index, char in enumerate(reversed(digits)):
        number = int(char)
        if index % 2 == 1:
            number *= 2
            if number > 9:
                number -= 9
        total += number
    return total % 10 == 0


def _mask_card(match: re.Match[str]) -> str:
    digits = re.sub(r"\D", "", match.group(0))
    if 13 <= len(digits) <= 19 and luhn_ok(digits):
        return "[CARD]"
    return match.group(0)


def _mask_phone(match: re.Match[str]) -> str:
    text = match.group(0)
    digits = len(re.sub(r"\D", "", text))
    separated = text.startswith("+") or bool(re.search(r"[ ()-]", text))
    return "[PHONE]" if separated and 9 <= digits <= 15 else text


def mask(text: str, keep: tuple[str, ...] = ()) -> str:
    """Masks e-mail, IBAN, card numbers (Luhn) and phone numbers. Strings in `keep` (the investigated
    identifiers) are left alone so the answer can still point at the record."""
    placeholders: dict[str, str] = {}
    for index, value in enumerate(k for k in keep if k):
        token = f"\x00K{index}\x00"
        placeholders[token] = value
        text = text.replace(value, token)
    text = _EMAIL.sub("[EMAIL]", text)
    text = _IBAN.sub("[IBAN]", text)
    text = _CARD.sub(_mask_card, text)
    text = _PHONE.sub(_mask_phone, text)
    for token, value in placeholders.items():
        text = text.replace(token, value)
    return text
