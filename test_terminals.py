"""Tests use synthetic process metadata and never send real key events."""
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import agents
import terminals


class TestTerminals(unittest.TestCase):
    @patch.dict(os.environ, TERMUX_APP_PID='100')
    @patch('terminals.processes')
    def test_tab_order_and_child_detection(self, procs):
        procs.return_value={
            40:(100,40,34819,720,'tmux: client'),
            98:(100,98,34816,620,'bash'),
            1:(98,98,34816,630,'codex'),
            21:(12,21,34817,632,'python'),
        }
        rows=terminals.tabs()
        self.assertEqual([x['title'] for x in rows],['Codex CLI','tmux'])
        self.assertEqual(rows[0]['key'],'98-620')
        self.assertEqual(rows[1]['tty'],'/dev/pts/3')

    @patch('terminals.output')
    @patch('terminals.tabs',return_value=[])
    def test_closed_tab_never_dispatches(self, tabs, output):
        with self.assertRaises(ValueError):
            terminals.jump('123-4')
        output.assert_not_called()

    @patch('terminals.time.sleep')
    @patch('terminals.output',side_effect=['127.0.0.1:5555 device']+['']*11)
    @patch('terminals.tabs',return_value=[dict(key='123-4',number=2)])
    def test_no_shortcut_in_another_app(self, tabs, output, sleep):
        terminals.jump('123-4')
        self.assertNotIn('keycombination',str(output.call_args_list))
        self.assertEqual(output.call_args.args[0],'termux-toast')

    @patch('terminals.output',return_value='')
    @patch('terminals.tabs',return_value=[dict(key='123-4',number=2)])
    def test_offline_fallback(self, tabs, output):
        terminals.jump('123-4')
        self.assertEqual(output.call_args.args[0],'termux-toast')

    @patch('terminals.output',side_effect=['127.0.0.1:5555 device','com.termux',''])
    @patch('terminals.tabs',side_effect=[[dict(key='123-4',number=i)] for i in (2,1,1)])
    def test_no_shortcut_after_reordering(self, tabs, output):
        terminals.jump('123-4')
        self.assertNotIn('keycombination',str(output.call_args_list))
        self.assertEqual(output.call_args.args[0],'termux-toast')


    @patch('agents.status',side_effect=RuntimeError)
    @patch('terminals.listing',return_value=dict(tabs=[{'key':'1-2'}],mux=[],pin=''))
    def test_status_failure_preserves_terminals(self,listing,status):
        result=agents.response('overview','all')
        self.assertIn('error',result)
        self.assertEqual(result['tabs'],[{'key':'1-2'}])

    @patch('agents.status',return_value=dict(agents={'agy':'running'},wake=True))
    @patch('terminals.listing',side_effect=OSError)
    def test_discovery_failure_preserves_agent_status(self,listing,status):
        result=agents.response('overview','all')
        self.assertIn('terminal_error',result)
        self.assertEqual(result['agents'],{'agy':'running'})

    @patch('terminals.servers',return_value=[])
    @patch('terminals.tabs',return_value=[dict(key='1-2',title='Codex CLI'),
                                         dict(key='3-4',title='bash')])
    def test_favorite_can_be_set_cleared_and_restored(self,tabs,servers):
        with tempfile.TemporaryDirectory() as folder, \
             patch.object(agents,'private',Path(folder)), patch.object(terminals,'STATE',Path(folder)):
            self.assertEqual(terminals.listing()['pin'],'1-2')
            self.assertEqual(agents.action('pin','3-4')['pin'],'3-4')
            with self.assertRaisesRegex(ValueError,'closed'):
                agents.action('pin','5-6')
            self.assertEqual(terminals.listing()['pin'],'3-4')
            self.assertEqual(agents.action('pin','none')['pin'],'')
            self.assertEqual(terminals.listing()['pin'],'')
            self.assertEqual(agents.action('pin','1-2')['pin'],'1-2')

    def test_claude_paths(self):
        with tempfile.TemporaryDirectory() as folder:
            item=Path(folder)
            for title,cmd,expected in [
                ('current',b'/opt/claude-code-termux/current\0','claude'),
                ('current',b'/usr/bin/claude\0','claude'),
                ('node',b'node\0/lib/@anthropic-ai/claude-code/cli.js\0','claude'),
                ('node',b'node\0main.js\0claude','node'),
                ('current',b'/foo/current\0','current')]:
                (item/'cmdline').write_bytes(cmd)
                self.assertEqual(terminals.process_title(item,title),expected)

    def test_unset_directories(self):
        with tempfile.TemporaryDirectory() as folder, patch.dict(os.environ,{'PREFIX':folder},clear=True):
            self.assertEqual(list(terminals.servers()),[])

    @patch('terminals.output')
    def test_adb_selection(self,out):
        out.return_value='127.0.0.1:3333 device\n192.168.1.100:5555 device'
        self.assertEqual(terminals.local_device(),'127.0.0.1:3333')
        out.return_value+='\n127.0.0.1:4321 device'
        self.assertIsNone(terminals.local_device())
        out.return_value+='\n127.0.0.1:5555 device'
        self.assertEqual(terminals.local_device(),'127.0.0.1:5555')

    @patch('terminals.servers',return_value=[('k',Path('phone-agents'),'$0','agy',['a','b'])])
    @patch('terminals.tabs',return_value=[dict(key=k,tty=k,number=i) for i,k in enumerate('ab',1)])
    def test_repeated_attachment(self,tabs,servers):
        self.assertEqual([row['title'] for row in terminals.listing()['tabs']],['Antigravity']*2)


if __name__=='__main__':
    unittest.main()
