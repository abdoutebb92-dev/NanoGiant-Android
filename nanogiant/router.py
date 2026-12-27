"""Small, dependency-free task router prototype for NanoGiant.

This module only classifies a request. It does not call a language model yet.
"""
from dataclasses import dataclass


@dataclass(frozen=True)
class Route:
    expert: str
    use_retrieval: bool
    use_verification: bool
    multi_sample: bool


def classify(text: str) -> Route:
    q = text.lower()

    code_terms = ("python", " c++", "javascript", "java", "код", "code", "برمج", "كود")
    math_terms = ("calculate", "equation", "integral", "الرياضيات", "احسب", "معادلة")
    reasoning_terms = ("prove", "why", "compare", "analyze", "برهن", "لماذا", "قارن", "حلل")

    if any(term in q for term in code_terms):
        return Route("code", False, True, False)
    if any(term in q for term in math_terms):
        return Route("math", True, True, True)
    if any(term in q for term in reasoning_terms):
        return Route("reasoning", True, True, True)
    return Route("general", True, False, False)
