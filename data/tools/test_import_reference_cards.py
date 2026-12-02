import json
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest


class ImportReferenceCardsTest(unittest.TestCase):
    def run_manifest(self, rows):
        with TemporaryDirectory() as temp:
            manifest = Path(temp) / 'cards.jsonl'
            manifest.write_text(''.join(json.dumps(row) + '\n' for row in rows), encoding='utf-8')
            return subprocess.run(
                [sys.executable, '-I', str(Path(__file__).with_name('import_reference_cards.py')),
                 str(manifest), '--dry-run'], capture_output=True, text=True, encoding='utf-8',
            )

    def test_dry_run_counts_valid_non_ascii_cards_by_source(self):
        card = {'source_repo': 'owner/recipes', 'source_path': '卡片/揭示.md', 'title': '揭示', 'body': '# 揭示'}
        result = self.run_manifest([card, dict(card, source_repo='heron')])
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual({'heron': 1, 'owner/recipes': 1}, json.loads(result.stdout)['sources'])

    def test_duplicate_source_path_is_rejected_before_connecting(self):
        card = {'source_repo': 'heron', 'source_path': 'recipe.md', 'title': 'Reveal', 'body': '# Reveal'}
        result = self.run_manifest([card, dict(card, body='Different body')])
        self.assertNotEqual(0, result.returncode)
        self.assertIn('duplicate card', result.stderr)

    def test_empty_body_is_rejected(self):
        card = {'source_repo': 'heron', 'source_path': 'recipe.md', 'title': 'Reveal', 'body': ' '}
        result = self.run_manifest([card])
        self.assertNotEqual(0, result.returncode)
        self.assertIn('body', result.stderr)

    def test_legacy_shelf_keeps_markdown_cards_and_excludes_non_cards(self):
        with TemporaryDirectory() as temp:
            root = Path(temp)
            for path, body in {
                'video-shotcraft/camera/push.md': '---\n一句话: 急推\n---\n示例',
                'huashu-art-motion/style-recipes/_进度.md': '# 旧货架已有进度卡\n正文',
                'heron-kit/stage.md': '# 舞台\n正文',
                'video-shotcraft/aesthetic-rules.md': '# 不是卡',
                'hyperframes-registry/blocks/light.html': '<html></html>',
                'video-shotcraft/camera/notes.md': '纯文本，无摘要',
            }.items():
                target = root / path
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_text(body, encoding='utf-8')
            result = subprocess.run(
                [sys.executable, '-I', str(Path(__file__).with_name('import_reference_cards.py')),
                 '--legacy-root', str(root), '--dry-run'], capture_output=True, text=True, encoding='utf-8',
            )
            self.assertEqual(0, result.returncode, result.stderr)
            self.assertEqual({'Vincentwei1021/video-shotcraft': 1, 'alchaincyf/huashu-art-motion': 1, 'heron': 1},
                             json.loads(result.stdout)['sources'])


if __name__ == '__main__':
    unittest.main()
