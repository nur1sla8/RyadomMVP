"""Порядок, в котором сервер звонит волонтёрам. Та же формула, что в приложении (CandidateRanker.java).

Баллы 0–100: опыт до 50, близость до 30, та же категория до 20. Веса выбраны вручную, не обучены.
Совпадение двух реализаций проверяет общий файл app/src/test/resources/eval/ranking_parity.csv.
"""
import math

MAX_EXPERIENCE, MAX_DISTANCE, MAX_CATEGORY = 50, 30, 20
EXPERIENCE_HALF, CATEGORY_HALF = 5, 2


def score(helped, helped_in_category, distance_m):
    """distance_m = None — расстояние неизвестно или координаты тестовые."""
    experience = MAX_EXPERIENCE * helped / (helped + EXPERIENCE_HALF)
    distance = 0 if distance_m is None else MAX_DISTANCE / (1 + distance_m / 1000)
    category = MAX_CATEGORY * helped_in_category / (helped_in_category + CATEGORY_HALF)
    return experience + distance + category


def sort_key(c):
    """Свободные раньше занятых, затем больше баллов, затем ближе, затем id, чтобы порядок не прыгал."""
    known = math.inf if c["distance"] is None else c["distance"]
    return c["busy"], -score(c["helped"], c["helpedInCategory"], c["distance"]), known, c["id"]
